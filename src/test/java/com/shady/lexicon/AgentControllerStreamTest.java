package com.shady.lexicon;

import com.shady.lexicon.api.AgentController;
import com.shady.lexicon.application.DictionaryRepository;
import com.shady.lexicon.application.IntentRouter;
import com.shady.lexicon.application.LexiconAgentService;
import com.shady.lexicon.infrastructure.llm.MockLlmClient;
import com.shady.lexicon.infrastructure.persistence.InMemorySeedDictionaryRepository;
import com.shady.lexicon.infrastructure.text.EnglishTokenizer;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Stage 3 HTTP surface: POST /api/v1/agent/chat/stream speaks
 * text/event-stream with evidence -> delta* -> done, including the
 * no-evidence path. Runs on the seed repository + mock LLM, no network.
 */
class AgentControllerStreamTest {

    private MockMvc mockMvc() {
        DictionaryRepository repo = new InMemorySeedDictionaryRepository();
        LexiconAgentService agent = new LexiconAgentService(new IntentRouter(),
                new EnglishTokenizer(), repo, new MockLlmClient());
        return MockMvcBuilders.standaloneSetup(new AgentController(agent, repo))
                .build();
    }

    private String streamBody(String message) throws Exception {
        MockMvc mvc = mockMvc();
        MvcResult result = mvc.perform(post("/api/v1/agent/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .content("{\"message\":\"" + message + "\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();
        result.getAsyncResult(5000);
        return mvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(
                        MediaType.TEXT_EVENT_STREAM))
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void hitStreamsEvidenceDeltasAndDone() throws Exception {
        String body = streamBody("ran 是什么意思");
        int evidence = body.indexOf("event:evidence");
        int delta = body.indexOf("event:delta");
        int done = body.indexOf("event:done");
        assertTrue(evidence >= 0 && delta > evidence && done > delta,
                "event order evidence -> delta -> done, body was:\n" + body);
        assertTrue(body.contains("\"grounded\":true"));
        assertTrue(body.contains("run"));
        assertTrue(body.contains("\"mode\":\"mock\""));
        assertTrue(body.contains("\"finishReason\":\"stop\""));
    }

    @Test
    void unknownWordStreamsEmptyEvidenceAndNotInDictionary() throws Exception {
        String body = streamBody("zzqxw 是什么意思");
        assertTrue(body.contains("event:evidence"), body);
        assertTrue(body.contains("\"grounded\":false"), body);
        assertTrue(body.contains("未收录"), body);
        assertTrue(body.contains("\"mode\":\"no-evidence\""), body);
        assertTrue(body.contains("event:done"), body);
    }
}
