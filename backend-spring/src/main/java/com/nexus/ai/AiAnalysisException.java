package com.nexus.ai;

/**
 * The AI provider could not produce a usable analysis. The message is client-safe and
 * deliberately contains none of the auto-reject keywords.
 */
public class AiAnalysisException extends Exception {

    public AiAnalysisException(String clientMessage) {
        super(clientMessage);
    }

    public AiAnalysisException(String clientMessage, Throwable cause) {
        super(clientMessage, cause);
    }
}
