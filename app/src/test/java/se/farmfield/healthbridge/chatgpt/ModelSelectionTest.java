package se.farmfield.healthbridge.chatgpt;

import org.json.*;
import org.junit.*;
import java.util.List;
import static org.junit.Assert.*;

public class ModelSelectionTest {
    private JSONArray models(String... slugs) throws Exception {
        JSONArray result = new JSONArray();
        for (String slug : slugs) result.put(new JSONObject().put("slug", slug).put("visibility", "list"));
        return result;
    }

    @Test public void defaultAndAutomaticPreferLunaOverSol() throws Exception {
        JSONArray catalog = models("gpt-6.2-sol", "gpt-6-luna", "gpt-6.1-terra");
        assertEquals("gpt-6-luna", ChatGptProtocol.selectModel(catalog, ChatGptConnection.DEFAULT_MODEL));
        assertEquals("gpt-6-luna", ChatGptProtocol.selectModel(catalog, ""));
    }

    @Test public void automaticCanUseFutureLunaAndSmallerModels() throws Exception {
        assertEquals("gpt-6.2-luna", ChatGptProtocol.selectModel(models("gpt-6.3-sol", "gpt-6.2-luna"), ""));
        assertEquals("gpt-mini", ChatGptProtocol.selectModel(models("gpt-6.3-sol", "gpt-mini"), ""));
    }

    @Test public void explicitChoiceOverridesAutomaticRanking() throws Exception {
        assertEquals("gpt-6.2-sol", ChatGptProtocol.selectModel(models("gpt-6-luna", "gpt-6.2-sol"), "gpt-6.2-sol"));
    }

    @Test public void unavailableExplicitChoiceNeverSilentlySwitches() throws Exception {
        try {
            ChatGptProtocol.selectModel(models("gpt-6.2-sol"), ChatGptConnection.DEFAULT_MODEL);
            fail("Must require a new selection");
        } catch (Exception expected) { assertTrue(expected.getMessage().contains("Settings")); }
    }

    @Test public void pickerCatalogRemovesDuplicatesAndHiddenEntries() throws Exception {
        JSONArray catalog = models("gpt-6-luna", "gpt-6-luna", "", "gpt-6.2-sol");
        catalog.put(new JSONObject().put("slug", "hidden").put("visibility", "hidden"));
        catalog.put(JSONObject.NULL);
        assertEquals(List.of("gpt-6-luna", "gpt-6.2-sol"), ChatGptProtocol.modelSlugs(catalog));
        assertTrue(ChatGptProtocol.modelSlugs(null).isEmpty());
    }

    @Test public void acceptsBriefingsCatalogFormatsAndVisibilityRules() throws Exception {
        JSONObject data = new JSONObject("{\"data\":[{\"id\":\"gpt-6-luna\"},{\"slug\":\"gpt-6.2-luna\",\"visibility\":\"default\"},{\"slug\":\"private-model\",\"visibility\":\"hidden\"}]}");
        JSONArray catalog = ChatGptProtocol.modelArray(data);
        assertEquals(List.of("gpt-6-luna", "gpt-6.2-luna"), ChatGptProtocol.modelSlugs(catalog));
        assertEquals("gpt-6-luna", ChatGptProtocol.selectModel(catalog, "gpt-6-luna"));
        assertEquals(2, ChatGptProtocol.modelSlugs(ChatGptProtocol.modelArray(new JSONObject().put("models", catalog))).size());
    }

    @Test public void reportsRespondingModelInsteadOfHello() throws Exception {
        String stream = "data: {\"type\":\"response.output_text.delta\",\"delta\":\"Hello\"}\n\n" +
                "data: {\"type\":\"response.completed\",\"response\":{\"model\":\"gpt-6-luna-2026\"}}\n\n";
        ChatGptProtocol.CompletedResponse result = ChatGptProtocol.completedResponse(stream);
        assertEquals("gpt-6-luna-2026", result.model);
        String status = ChatGptProtocol.testSuccess(result.model, "model default");
        assertTrue(status.contains("Connected successfully"));
        assertTrue(status.contains(result.model));
        assertTrue(status.contains("Thinking: model default"));
        assertFalse(status.contains("Hello"));
    }

    @Test public void acceptsCompletedTextAndRejectsFailedOrIncompleteTests() throws Exception {
        String completed = "data: {\"type\":\"response.completed\",\"response\":{\"model\":\"gpt-6-luna\",\"output\":[{\"content\":[{\"type\":\"output_text\",\"text\":\"Hello\"}]}]}}\n\n";
        assertEquals("Hello", ChatGptProtocol.completedResponse(completed).text);
        for (String invalid : List.of("data: {\"type\":\"response.failed\"}\n\n", "data: {\"type\":\"response.output_text.delta\",\"delta\":\"Hello\"}\n\n")) {
            try { ChatGptProtocol.completedResponse(invalid); fail("Incomplete response accepted"); }
            catch (Exception expected) { }
        }
    }

    @Test public void thinkingFollowsBriefingsSupportedModelRules() {
        assertNull(ChatGptProtocol.reasoningFor("gpt-6-luna", "default"));
        assertNull(ChatGptProtocol.reasoningFor("legacy-model", "high"));
        assertEquals("low", ChatGptProtocol.reasoningFor("gpt-6-luna", "low"));
        assertTrue(ChatGptProtocol.httpFailure(400, "{\"error\":{\"message\":\"reasoning not supported\"}}").contains("Model default"));
    }
}
