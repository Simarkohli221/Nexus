package com.nexus.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.support.OpenRouterStub;
import com.nexus.support.OpenRouterStub.Reply;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The real client over real HTTP against a local stand-in for OpenRouter.
 */
class OpenRouterClientTest {

    private static final String KEY = "test-key-not-a-secret";
    private static final OpenRouterStub stub = new OpenRouterStub();
    private final ObjectMapper mapper = new ObjectMapper();

    @AfterAll
    static void stop() {
        stub.close();
    }

    @BeforeEach
    void reset() {
        stub.reset();
    }

    private OpenRouterClient client(String apiKey, Duration readTimeout) {
        return new OpenRouterClient(new OpenRouterProperties(apiKey, stub.baseUrl(), "openrouter/free",
                Duration.ofSeconds(2), readTimeout, 200), mapper);
    }

    private OpenRouterClient client() {
        return client(KEY, Duration.ofSeconds(5));
    }

    @Test
    void returnsAnalysisAndSendsModelKeyPromptAndText() throws Exception {
        stub.respond(body -> Reply.ok(OpenRouterStub.analysis("ID Card", "ID card of Asha Rao", "Photo blurry")));

        AiDocumentAnalysis result = client().analyze("STUDENT IDENTITY CARD Asha Rao");

        assertThat(result.documentType()).isEqualTo("ID Card");
        assertThat(result.summary()).isEqualTo("ID card of Asha Rao");
        assertThat(result.issues()).containsExactly("Photo blurry");
        OpenRouterStub.Request request = stub.requests().get(0);
        assertThat(request.authorization()).isEqualTo("Bearer " + KEY);
        JsonNode body = mapper.readTree(request.body());
        assertThat(body.get("model").asText()).isEqualTo("openrouter/free");
        assertThat(body.get("messages").get(0).get("role").asText()).isEqualTo("system");
        assertThat(body.get("messages").get(0).get("content").asText()).contains("document_type", "Lab Clearance");
        assertThat(body.get("messages").get(1).get("content").asText()).isEqualTo("OCR TEXT:\nSTUDENT IDENTITY CARD Asha Rao");
    }

    @Test
    void acceptsMarkdownFencedJsonLikeNode() throws Exception {
        stub.respond(body -> Reply.ok(OpenRouterStub.completion(
                "```json\n{\"document_type\":\"Fee Receipt\",\"summary\":\"Paid\",\"issues\":[]}\n```")));
        assertThat(client().analyze("FEE RECEIPT").documentType()).isEqualTo("Fee Receipt");
    }

    @Test
    void cutsLongOcrTextAndCapsTheAnswer() throws Exception {
        String[] many = new String[30];
        java.util.Arrays.fill(many, "x".repeat(600));
        stub.respond(body -> Reply.ok(OpenRouterStub.analysis("ID Card", "s", many)));

        AiDocumentAnalysis result = client().analyze("y".repeat(1000));

        assertThat(mapper.readTree(stub.requests().get(0).body()).get("messages").get(1).get("content").asText())
                .hasSize("OCR TEXT:\n".length() + 200);
        assertThat(result.issues()).hasSize(OpenRouterClient.MAX_ISSUES)
                .allSatisfy(i -> assertThat(i).hasSize(OpenRouterClient.MAX_ISSUE_CHARS));
    }

    @Test
    void missingApiKeyFailsWithoutCallingTheProvider() {
        assertThatThrownBy(() -> client("  ", Duration.ofSeconds(5)).analyze("text"))
                .isInstanceOf(AiAnalysisException.class).hasMessage("AI analysis is not configured");
        assertThat(stub.requests()).isEmpty();
    }

    @Test
    void timeoutFails() {
        stub.respond(body -> new Reply(200, OpenRouterStub.analysis("ID Card", "late"), 3000));
        assertThatThrownBy(() -> client(KEY, Duration.ofMillis(500)).analyze("text"))
                .isInstanceOf(AiAnalysisException.class).hasMessage("AI provider timed out");
    }

    @Test
    void httpErrorsFail() {
        stub.respond(body -> new Reply(500, "{\"error\":{\"message\":\"boom\"}}", 0));
        assertThatThrownBy(() -> client().analyze("text")).hasMessage("AI provider returned an error");
        stub.respond(body -> new Reply(401, "{\"error\":{\"message\":\"no auth\"}}", 0));
        assertThatThrownBy(() -> client().analyze("text")).hasMessage("AI provider rejected the credentials");
        stub.respond(body -> new Reply(429, "{}", 0));
        assertThatThrownBy(() -> client().analyze("text")).hasMessage("AI provider rate limit reached");
        stub.respond(body -> Reply.ok("{\"error\":{\"message\":\"model overloaded\",\"code\":502}}"));
        assertThatThrownBy(() -> client().analyze("text")).hasMessage("AI provider returned an error");
    }

    @Test
    void unreachableProviderFails() {
        OpenRouterClient unreachable = new OpenRouterClient(new OpenRouterProperties(KEY, "http://127.0.0.1:9/v1",
                "m", Duration.ofSeconds(1), Duration.ofSeconds(1), 200), mapper);
        assertThatThrownBy(() -> unreachable.analyze("text")).isInstanceOf(AiAnalysisException.class)
                .hasMessageStartingWith("AI provider");
    }

    @Test
    void malformedAnswersFail() {
        for (String content : new String[] {
                "I think this is an ID card.",
                "{not json}",
                "{\"summary\":\"no type\",\"issues\":[]}",
                "{\"document_type\":\"ID Card\",\"summary\":\"s\",\"issues\":\"not an array\"}",
                "{\"document_type\":\"ID Card\",\"summary\":\"s\",\"issues\":[1, 2]}",
                "{\"document_type\":\"ID Card\",\"summary\":\"s\"}"}) {
            stub.respond(body -> Reply.ok(OpenRouterStub.completion(content)));
            assertThatThrownBy(() -> client().analyze("text"))
                    .as(content).hasMessage("AI provider returned a malformed response");
        }
        for (String body : new String[] {"not json at all", "{\"choices\":[]}", ""}) {
            stub.respond(b -> Reply.ok(body));
            assertThatThrownBy(() -> client().analyze("text")).as(body).isInstanceOf(AiAnalysisException.class);
        }
    }

    @Test
    void failureMessagesNeverTriggerTheAutoRejectKeywords() {
        for (String message : new String[] {"AI analysis is not configured", "AI provider timed out",
                "AI provider returned an error", "AI provider rejected the credentials", "AI provider rate limit reached",
                "AI provider could not be reached", "AI provider returned a malformed response", "Text extraction failed"}) {
            assertThat(com.nexus.application.CriticalIssueDetector.isCritical(message)).as(message).isFalse();
        }
    }

    @Test
    void propertiesNeverPrintTheKey() {
        OpenRouterProperties properties = new OpenRouterProperties("sk-or-very-secret", stub.baseUrl(), "m",
                Duration.ofSeconds(1), Duration.ofSeconds(1), 200);
        assertThat(properties.toString()).doesNotContain("very-secret").contains("<set>");
    }
}
