package com.taichiflow.app.launch;
import org.junit.Test;
import java.util.Map;
import static org.junit.Assert.*;

public class AttributionStateTest {
    @Test public void organicIsOnlyCreatedFromConfirmedSuccess() {
        AttributionState state = new AttributionState();
        assertFalse(state.recordSuccess("uid", null));
        assertEquals(Map.of("af_id", "uid"), state.matching("uid"));
        assertTrue(state.recordSuccess("uid", Map.of("af_status", "Organic")));
        assertEquals("organic", state.matching("uid").get("media_source"));
        assertFalse(state.matching("uid").containsKey("campaign"));
    }
    @Test public void wrongUidCannotReusePreviousInstallAttribution() {
        AttributionState state = new AttributionState();
        state.recordSuccess("old", Map.of("af_status", "Non-organic", "media_source", "Test", "campaign", "install_test"));
        assertEquals(Map.of("af_id", "new"), state.matching("new"));
        assertTrue(state.matching(null).isEmpty());
    }
    @Test public void lateSuccessWorksAfterMissingOrInvalidResponse() {
        AttributionState state = new AttributionState();
        assertFalse(state.recordSuccess("uid", Map.of("af_status", "timeout")));
        assertFalse(state.matching("uid").containsKey("af_status"));
        assertTrue(state.recordSuccess("uid", Map.of("af_status", "Non-organic", "campaign", "install_test")));
        assertEquals("install_test", state.matching("uid").get("campaign"));
        assertFalse(state.recordSuccess("uid", Map.of()));
        assertEquals("Non-organic", state.matching("uid").get("af_status"));
    }
    @Test public void invalidSourceAndCampaignAreNotForwarded() {
        AttributionState state = new AttributionState();
        state.recordSuccess("uid", Map.of("af_status", "Non-organic", "media_source", "Unknown", "campaign", "{campaign}"));
        assertFalse(state.matching("uid").containsKey("media_source"));
        assertFalse(state.matching("uid").containsKey("campaign"));
    }
}
