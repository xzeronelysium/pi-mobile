package dev.pi.mobile.chat

import org.json.JSONObject

/**
 * The phone-first marketplace, as a pure projection of the host's `marketplace` frame
 * (`runtime/src/host/marketplace.mjs`).
 *
 * The catalog is local — a bundled seed plus workspace side-loads (JSON files under
 * `.pi-marketplace`) — because this phone has no server, no Computer Use and no downloadable
 * CLIs. Installing copies the template (never conversations, memories, models or files): an
 * agent becomes a bot, a skill becomes a library markdown file, an extension becomes a stored
 * MCP server the person connects in Settings → MCP. Sharing exports a bot or skill as JSON for
 * the share sheet; importing validates before anything is written.
 */
enum class MarketplaceTab(val title: String) {
  Agents("Agents"),
  Skills("Skills"),
  Extensions("Extensions"),
}

/** One skill inside an agent template: installed with the agent unless already present. */
data class MarketplaceSkillTemplate(
  val name: String,
  val description: String = "",
  val instructions: String = "",
)

/** One installable teammate: its fields, not a bot that already exists. */
data class MarketplaceAgentTemplate(
  val id: String,
  val name: String,
  val avatar: String = "",
  val role: String = "",
  val instructions: String = "",
  val approvalMode: String = "full",
  val isChiefOfStaff: Boolean = false,
  /** `seed` for the bundled catalog, `file` for a workspace side-load. */
  val source: String = "seed",
  val skills: List<MarketplaceSkillTemplate> = emptyList(),
)

/** One installable skill playbook. */
data class MarketplaceSkillListing(
  val id: String,
  val name: String,
  val description: String = "",
  val instructions: String = "",
  val source: String = "seed",
)

/** One installable MCP preset: a name and an https URL, never credentials. */
data class MarketplaceExtensionListing(
  val id: String,
  val name: String,
  val url: String = "",
  val description: String = "",
  val source: String = "seed",
)

/** The whole catalog, whichever way it was reached. */
data class MarketplaceListings(
  val agents: List<MarketplaceAgentTemplate> = emptyList(),
  val skills: List<MarketplaceSkillListing> = emptyList(),
  val extensions: List<MarketplaceExtensionListing> = emptyList(),
  /** Per-file side-load failures: one bad file never blanks the catalog beside it. */
  val errors: List<String> = emptyList(),
) {
  val isEmpty: Boolean get() = agents.isEmpty() && skills.isEmpty() && extensions.isEmpty()
}

/** The marketplace screen's own state: the tab, the catalog, the open listing, the in-flight call. */
data class MarketplaceState(
  val tab: MarketplaceTab = MarketplaceTab.Agents,
  val listings: MarketplaceListings = MarketplaceListings(),
  /** The open listing's id; null shows the list. */
  val selectedId: String? = null,
  /** True while an install or import round-trips the runtime. */
  val busy: Boolean = false,
  val loading: Boolean = true,
)

object MarketplaceReducer {
  fun initial(): MarketplaceState = MarketplaceState()

  fun loaded(listings: MarketplaceListings): MarketplaceState =
    MarketplaceState(listings = listings, loading = false)

  fun refresh(state: MarketplaceState, listings: MarketplaceListings): MarketplaceState =
    state.copy(listings = listings, loading = false, busy = false, selectedId = state.selectedId?.takeIf { id -> listings.allIds.contains(id) })

  fun selectTab(state: MarketplaceState, tab: MarketplaceTab): MarketplaceState =
    state.copy(tab = tab, selectedId = null)

  fun select(state: MarketplaceState, id: String?): MarketplaceState =
    state.copy(selectedId = id)

  fun markBusy(state: MarketplaceState): MarketplaceState = state.copy(busy = true)

  fun clearBusy(state: MarketplaceState): MarketplaceState = state.copy(busy = false)

  fun selectedAgent(state: MarketplaceState): MarketplaceAgentTemplate? =
    state.selectedId?.let { id -> state.listings.agents.firstOrNull { it.id == id } }

  fun selectedSkill(state: MarketplaceState): MarketplaceSkillListing? =
    state.selectedId?.let { id -> state.listings.skills.firstOrNull { it.id == id } }

  fun selectedExtension(state: MarketplaceState): MarketplaceExtensionListing? =
    state.selectedId?.let { id -> state.listings.extensions.firstOrNull { it.id == id } }

  /** Where a listing came from, in the row's own quiet words. */
  fun sourceLabel(source: String): String = when (source) {
    "seed" -> "Built in"
    "file" -> "On this phone"
    else -> source
  }

  private val MarketplaceListings.allIds: Set<String>
    get() = agents.map { it.id }.toSet() + skills.map { it.id } + extensions.map { it.id }

  /** Parse the `marketplace` frame. A listing without an id or name is dropped, never invented. */
  fun parse(value: JSONObject?): MarketplaceListings {
    if (value == null) return MarketplaceListings()
    return MarketplaceListings(
      agents = parseAgents(value.optJSONArray("agents")),
      skills = parseSkills(value.optJSONArray("skills")),
      extensions = parseExtensions(value.optJSONArray("extensions")),
      errors = strings(value.optJSONArray("errors")),
    )
  }

  private fun parseAgents(array: org.json.JSONArray?): List<MarketplaceAgentTemplate> {
    if (array == null) return emptyList()
    return buildList {
      for (index in 0 until array.length()) {
        val row = array.optJSONObject(index) ?: continue
        val id = row.optString("id")
        val name = row.optString("name")
        if (id.isBlank() || name.isBlank()) continue
        add(
          MarketplaceAgentTemplate(
            id = id,
            name = name,
            avatar = row.optString("avatar"),
            role = row.optString("role"),
            instructions = row.optString("instructions"),
            approvalMode = row.optString("approvalMode").takeIf { it == "ask" || it == "auto" || it == "full" } ?: "full",
            isChiefOfStaff = row.optBoolean("isChiefOfStaff", false),
            source = row.optString("source").takeIf { it.isNotBlank() } ?: "seed",
            skills = parseEmbeddedSkills(row.optJSONArray("skills")),
          ),
        )
      }
    }
  }

  private fun parseEmbeddedSkills(array: org.json.JSONArray?): List<MarketplaceSkillTemplate> {
    if (array == null) return emptyList()
    return buildList {
      for (index in 0 until array.length()) {
        val row = array.optJSONObject(index) ?: continue
        val name = row.optString("name")
        if (name.isBlank()) continue
        add(
          MarketplaceSkillTemplate(
            name = name,
            description = row.optString("description"),
            instructions = row.optString("instructions"),
          ),
        )
      }
    }
  }

  private fun parseSkills(array: org.json.JSONArray?): List<MarketplaceSkillListing> {
    if (array == null) return emptyList()
    return buildList {
      for (index in 0 until array.length()) {
        val row = array.optJSONObject(index) ?: continue
        val id = row.optString("id")
        val name = row.optString("name")
        if (id.isBlank() || name.isBlank()) continue
        add(
          MarketplaceSkillListing(
            id = id,
            name = name,
            description = row.optString("description"),
            instructions = row.optString("instructions"),
            source = row.optString("source").takeIf { it.isNotBlank() } ?: "seed",
          ),
        )
      }
    }
  }

  private fun parseExtensions(array: org.json.JSONArray?): List<MarketplaceExtensionListing> {
    if (array == null) return emptyList()
    return buildList {
      for (index in 0 until array.length()) {
        val row = array.optJSONObject(index) ?: continue
        val id = row.optString("id")
        val name = row.optString("name")
        if (id.isBlank() || name.isBlank()) continue
        add(
          MarketplaceExtensionListing(
            id = id,
            name = name,
            url = row.optString("url"),
            description = row.optString("description"),
            source = row.optString("source").takeIf { it.isNotBlank() } ?: "seed",
          ),
        )
      }
    }
  }

  private fun strings(array: org.json.JSONArray?): List<String> {
    if (array == null) return emptyList()
    return buildList {
      for (index in 0 until array.length()) {
        val value = array.optString(index)
        if (value.isNotBlank() && value != "null") add(value)
      }
    }
  }
}
