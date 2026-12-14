package com.prsentinel.client.llm;

/** The language model could not be reached or returned an error. The message is shown in the review warnings. */
public class LlmException extends RuntimeException {

    public LlmException(String message) {
        super(message);
    }

    public LlmException(String message, Throwable cause) {
        super(message, cause);
    }
}
