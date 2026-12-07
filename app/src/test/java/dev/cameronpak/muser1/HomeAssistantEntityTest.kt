package dev.cameronpak.muser1

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAssistantEntityTest {
    private fun entity(id: String, state: String): HomeAssistantEntity =
        HomeAssistantEntity.fromJson(
            JSONObject()
                .put("entity_id", id)
                .put("state", state)
                .put("attributes", JSONObject().put("friendly_name", "Test device"))
        )

    @Test
    fun switchStateUsesTheLatestHomeAssistantValue() {
        val on = entity("switch.desk_lamp", "on")
        val off = entity("switch.desk_lamp", "off")

        assertTrue(on.isSelectable)
        assertTrue(on.hasSwitch)
        assertTrue(on.desiredOn)
        assertEquals("On", on.displayState)
        assertFalse(off.desiredOn)
        assertEquals("Off", off.displayState)
    }

    @Test
    fun lockStateIsMappedToLockedAndUnlockedSemantics() {
        assertTrue(entity("lock.front_door", "unlocked").desiredOn)
        assertFalse(entity("lock.front_door", "locked").desiredOn)
    }

    @Test
    fun automationCanBeEnabledAndRunSeparately() {
        val automation = entity("automation.goodnight", "on")

        assertTrue(automation.isSelectable)
        assertTrue(automation.hasSwitch)
        assertTrue(automation.desiredOn)
        assertEquals("Enabled", automation.displayState)
        assertEquals("Disabled", entity("automation.goodnight", "off").displayState)
    }

    @Test
    fun scenesScriptsAndButtonsAreOneShotActions() {
        listOf("scene.movie_time", "script.close_house", "button.restart_router", "input_button.doorbell")
            .forEach { id ->
                val item = entity(id, "unknown")
                assertTrue("$id should be selectable", item.isSelectable)
                assertFalse("$id should not be shown as an on/off switch", item.hasSwitch)
            }
    }

    @Test
    fun unavailableEntitiesAreNotReportedAsOn() {
        val item = entity("light.hallway", "unavailable")

        assertFalse(item.desiredOn)
        assertEquals("Unavailable", item.displayState)
    }
}
