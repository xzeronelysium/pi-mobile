package dev.pi.mobile.chat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone-first marketplace reducer: tabs, selection, the parsed catalog, and the rule that a
 * refresh keeps the open listing only while it still exists.
 */
class MarketplaceReducerTest {

  private fun catalogJson(): JSONObject = JSONObject()
    .put("agents", JSONArray().apply {
      put(JSONObject().put("id", "seed:coordinator").put("name", "Coordinator").put("role", "CoS").put("approvalMode", "full").put("isChiefOfStaff", true).put("source", "seed"))
      put(JSONObject().put("id", "file:echo.json").put("name", "Echo").put("instructions", "Sort.").put("source", "file"))
      put(JSONObject().put("name", "Nameless"))
    })
    .put("skills", JSONArray().apply {
      put(JSONObject().put("id", "seed:read-document").put("name", "read-document").put("description", "Summarize.").put("source", "seed"))
    })
    .put("extensions", JSONArray())
    .put("errors", JSONArray().apply { put("broken.json: not JSON") })

  @Test fun `parse keeps usable listings and drops the unusable ones`() {
    val listings = MarketplaceReducer.parse(catalogJson())
    assertEquals(2, listings.agents.size)
    assertEquals("Coordinator", listings.agents[0].name)
    assertTrue(listings.agents[0].isChiefOfStaff)
    assertEquals("Echo", listings.agents[1].name)
    assertEquals("file", listings.agents[1].source)
    assertEquals(1, listings.skills.size)
    assertEquals("/read-document", "/${listings.skills[0].name}")
    assertEquals(listOf("broken.json: not JSON"), listings.errors)
  }

  @Test fun `unknown approval reads as full and unknown source as seed`() {
    val listings = MarketplaceReducer.parse(
      JSONObject().put("agents", JSONArray().apply {
        put(JSONObject().put("id", "x").put("name", "X").put("approvalMode", "sometimes"))
      }),
    )
    assertEquals("full", listings.agents[0].approvalMode)
    assertEquals("seed", listings.agents[0].source)
  }

  @Test fun `tabs clear the selection and refresh keeps it only while it exists`() {
    var state = MarketplaceReducer.loaded(MarketplaceReducer.parse(catalogJson()))
    state = MarketplaceReducer.select(state, "seed:coordinator")
    assertEquals("Coordinator", MarketplaceReducer.selectedAgent(state)?.name)
    state = MarketplaceReducer.selectTab(state, MarketplaceTab.Skills)
    assertNull(MarketplaceReducer.selectedAgent(state))
    assertEquals(MarketplaceTab.Skills, state.tab)

    state = MarketplaceReducer.select(MarketplaceReducer.loaded(MarketplaceReducer.parse(catalogJson())), "seed:coordinator")
    val pruned = MarketplaceReducer.refresh(state, MarketplaceListings())
    assertNull(MarketplaceReducer.selectedAgent(pruned))
  }

  @Test fun `source labels speak plainly`() {
    assertEquals("Built in", MarketplaceReducer.sourceLabel("seed"))
    assertEquals("On this phone", MarketplaceReducer.sourceLabel("file"))
  }
}
