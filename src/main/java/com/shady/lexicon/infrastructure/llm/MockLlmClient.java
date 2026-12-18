package com.shady.lexicon.infrastructure.llm;

import com.shady.lexicon.application.LlmPort;

import java.util.List;

/**
 * Offline mock LLM: no network, no API key. It template-renders the
 * dictionary evidence that the agent already retrieved into the prompt,
 * so the full chat flow (routing -> retrieval -> generation -> evidence)
 * runs end to end for local development, demos and CI smoke tests.
 * Enabled automatically when LLM_MODE=auto and no API key is configured,
 * or explicitly with LLM_MODE=mock. See LlmConfig.
 */
public class MockLlmClient implements LlmPort {

    @Override
    public boolean isConfigured() {
        return true;
    }

    @Override
    public String mode() {
        return "mock";
    }

    /**
     * Stage 3: mock streaming. Renders the same template answer as
     * {@link #chat} and emits it in small chunks (concatenation equals the
     * blocking answer exactly), honouring client cancellation between
     * chunks. No artificial delay: tests and demos stay fast; a real
     * provider supplies the pacing in production.
     */
    @Override
    public StreamResult chatStream(List<Message> messages, StreamHandler handler) {
        if (handler.isCancelled()) {
            throw new StreamCancelledException();
        }
        ChatResult result = chat(messages);
        for (String chunk : LlmPort.chunkText(result.content(), 24)) {
            if (handler.isCancelled()) {
                throw new StreamCancelledException();
            }
            handler.onDelta(chunk);
        }
        return new StreamResult(result.model(), result.promptTokens(),
                result.completionTokens(), "stop");
    }

    @Override
    public ChatResult chat(List<Message> messages) {
        String user = messages.stream()
                .filter(m -> "user".equals(m.role()))
                .map(Message::content)
                .reduce("", (a, b) -> b);
        String evidence = extractEvidence(user);
        String answer;
        if (evidence.isBlank() || evidence.contains("(no evidence retrieved)")) {
            answer = "（离线 Mock 模式）词典中未检索到相关词条。"
                    + "请先导入词典数据，或配置真实 LLM 后重试。";
        } else {
            answer = "（离线 Mock 模式，未调用外部 LLM）根据词典证据：\n" + evidence;
        }
        return new ChatResult(answer, "mock-lexicon", 0, 0);
    }

    private String extractEvidence(String prompt) {
        String marker = "Dictionary evidence:";
        int idx = prompt.indexOf(marker);
        if (idx < 0) return "";
        return prompt.substring(idx + marker.length()).trim();
    }
}
