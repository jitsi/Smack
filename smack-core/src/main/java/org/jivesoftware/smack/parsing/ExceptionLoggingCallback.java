/**
 *
 * Copyright 2013-2019 Florian Schmaus.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.jivesoftware.smack.parsing;

import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.jivesoftware.smack.UnparseableStanza;

/**
 * Simple parsing exception callback that only logs the encountered parsing exception to java util logging.
 * <p>
 * The callback bounds what it writes to the log:
 * </p>
 * <ul>
 * <li>A record has the type and the message of the exception, the size of the stanza, and the first
 * {@value #MAX_LOGGED_LENGTH} characters of the stanza. Longer texts are cut.</li>
 * <li>Only the first record of a callback has a stack trace.</li>
 * <li>A callback writes at most one record each second. The next record states how many records were suppressed.</li>
 * </ul>
 *
 * @author Florian Schmaus
 *
 */
public class ExceptionLoggingCallback implements ParsingExceptionCallback {
    private static final Logger LOGGER = Logger.getLogger(ExceptionLoggingCallback.class.getName());

    /**
     * The maximum number of characters of the stanza, and of the message of the exception, in a log record.
     */
    static final int MAX_LOGGED_LENGTH = 200;

    private static final long MIN_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(1);

    private static final int MAX_CAUSE_DEPTH = 5;

    private final Logger logger;
    private final NanoClock nanoClock;

    private boolean recordWritten;
    private long lastRecordNanos;
    private long suppressedRecords;

    public ExceptionLoggingCallback() {
        this(LOGGER, new NanoClock() {
            @Override
            public long nanoTime() {
                return System.nanoTime();
            }
        });
    }

    ExceptionLoggingCallback(Logger logger, NanoClock nanoClock) {
        this.logger = logger;
        this.nanoClock = nanoClock;
    }

    @Override
    public void handleUnparsableStanza(UnparseableStanza unparsed) {
        final long now = nanoClock.nanoTime();
        final long suppressed;
        final boolean first;
        synchronized (this) {
            if (recordWritten && now - lastRecordNanos < MIN_INTERVAL_NANOS) {
                suppressedRecords++;
                return;
            }
            first = !recordWritten;
            recordWritten = true;
            lastRecordNanos = now;
            suppressed = suppressedRecords;
            suppressedRecords = 0;
        }

        Exception exception = unparsed.getParsingException();
        CharSequence content = unparsed.getContent();

        StringBuilder message = new StringBuilder("Smack message parsing exception");
        if (exception != null) {
            message.append(" (").append(describe(exception)).append(')');
        }
        if (content != null) {
            message.append(". Stanza size: ").append(content.length()).append(" characters. Content");
            if (content.length() > MAX_LOGGED_LENGTH) {
                message.append(" (first ").append(MAX_LOGGED_LENGTH).append(" characters)");
            }
            message.append(": '").append(truncate(content)).append('\'');
        }
        if (suppressed > 0) {
            message.append(". ").append(suppressed).append(" records were suppressed since the last record.");
        }

        // The logged stack trace is a copy that has bounded messages.
        Throwable thrown = first && exception != null ? new BoundedThrowable(exception, 0) : null;
        logger.log(Level.WARNING, message.toString(), thrown);
    }

    /**
     * A source of time. Used instead of a standard functional interface, because Smack supports old Android versions.
     */
    interface NanoClock {
        long nanoTime();
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        String type = throwable.getClass().getName();
        return message == null ? type : type + ": " + truncate(message);
    }

    /**
     * Cut a text to the maximum length, and replace the control characters, so that the text is one line.
     */
    private static String truncate(CharSequence text) {
        Objects.requireNonNull(text, "text");
        int length = Math.min(text.length(), MAX_LOGGED_LENGTH);
        StringBuilder sb = new StringBuilder(length + 3);
        for (int i = 0; i < length; i++) {
            char c = text.charAt(i);
            sb.append(Character.isISOControl(c) ? '?' : c);
        }
        if (text.length() > length) {
            sb.append("...");
        }
        return sb.toString();
    }

    /**
     * A copy of a throwable with the same stack trace and a message of bounded size. The cause chain is copied up to
     * {@value #MAX_CAUSE_DEPTH} levels.
     */
    @SuppressWarnings("OverrideThrowableToString")
    private static final class BoundedThrowable extends Throwable {
        private static final long serialVersionUID = 1L;

        private final String description;

        BoundedThrowable(Throwable original, int depth) {
            description = describe(original);
            setStackTrace(original.getStackTrace());
            Throwable cause = original.getCause();
            if (cause != null && cause != original && depth < MAX_CAUSE_DEPTH) {
                initCause(new BoundedThrowable(cause, depth + 1));
            }
        }

        @Override
        public String toString() {
            return description;
        }
    }
}
