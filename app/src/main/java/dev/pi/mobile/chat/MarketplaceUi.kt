package dev.pi.mobile.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import dev.pi.mobile.PiAccent
import dev.pi.mobile.PiBackground
import dev.pi.mobile.PiError
import dev.pi.mobile.PiForeground
import dev.pi.mobile.PiIcons
import dev.pi.mobile.PiSecondary
import dev.pi.mobile.theme.PiLabel
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType

/**
 * The phone-first marketplace: installable teammates, skills and MCP presets from the local
 * catalog — the bundled seed plus side-loaded workspace files — with nothing to download and no
 * server to join. Agents install as bots, skills as library files, extensions as stored (never
 * connected, never credentialed) MCP servers.
 */
@Composable
internal fun MarketplaceScreen(
  state: MarketplaceState,
  installedSkills: List<CommandRow>,
  mcp: McpState,
  notice: String?,
  onBack: () -> Unit,
  onTab: (MarketplaceTab) -> Unit,
  onSelect: (String?) -> Unit,
  onInstall: (kind: String, id: String) -> Unit,
  onImport: () -> Unit,
  onShareSkill: (String) -> Unit,
  onDismissNotice: () -> Unit,
) {
  Column(
    Modifier
      .fillMaxSize()
      .background(PiBackground)
      .padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()),
  ) {
    Row(
      Modifier
        .fillMaxWidth()
        .padding(horizontal = PiSpace.Screen, vertical = PiSpace.x2),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        painter = painterResource(PiIcons.back),
        contentDescription = "Back",
        tint = PiSecondary,
        modifier = Modifier
          .size(PiGeometry.Icon)
          .clickable(role = Role.Button) { onBack() },
      )
      Spacer(Modifier.width(PiSpace.x3))
      PiLabel("MARKETPLACE", color = PiSecondary, modifier = Modifier.weight(1f))
      Text(
        "Import",
        style = PiType.UiSmall,
        color = PiAccent,
        modifier = Modifier.clickable(role = Role.Button) { onImport() },
      )
    }
    PiRule()
    Row(
      Modifier
        .fillMaxWidth()
        .padding(horizontal = PiSpace.Screen, vertical = PiSpace.x2),
      horizontalArrangement = Arrangement.spacedBy(PiSpace.x4),
    ) {
      for (tab in MarketplaceTab.entries) {
        Text(
          tab.title,
          style = PiType.UiSmall,
          color = if (state.tab == tab) PiAccent else PiSecondary,
          modifier = Modifier.clickable(role = Role.Button) { onTab(tab) },
        )
      }
    }
    PiRule()
    val selected = state.selectedId
    if (selected != null) {
      MarketplaceDetail(
        state = state,
        installedSkills = installedSkills,
        mcp = mcp,
        onClose = { onSelect(null) },
        onInstall = onInstall,
        onShareSkill = onShareSkill,
      )
    } else {
      MarketplaceList(
        state = state,
        installedSkills = installedSkills,
        mcp = mcp,
        onSelect = onSelect,
        onShareSkill = onShareSkill,
      )
    }
  }
  notice?.let { NoticeDialog("Marketplace", it, onDismissNotice) }
}

@Composable
private fun MarketplaceList(
  state: MarketplaceState,
  installedSkills: List<CommandRow>,
  mcp: McpState,
  onSelect: (String) -> Unit,
  onShareSkill: (String) -> Unit,
) {
  LazyColumn(Modifier.fillMaxSize().padding(horizontal = PiSpace.Screen)) {
    if (state.loading) {
      item(key = "loading") { ListNote("Reading the catalog…") }
    } else {
      when (state.tab) {
        MarketplaceTab.Agents -> {
          if (state.listings.agents.isEmpty()) item(key = "empty") { ListNote("No agent templates. Import one to start.") }
          state.listings.agents.forEach { agent ->
            item(key = agent.id) {
              MarketplaceRow(
                title = agent.name,
                badge = if (agent.isChiefOfStaff) "Chief of Staff" else null,
                detail = agent.role.ifBlank { BotListReducer.approvalLabel(agent.approvalMode) },
                meta = MarketplaceReducer.sourceLabel(agent.source),
                onOpen = { onSelect(agent.id) },
              )
            }
          }
        }
        MarketplaceTab.Skills -> {
          if (installedSkills.isNotEmpty()) {
            item(key = "installed-label") { PiLabel("INSTALLED", color = PiSecondary, modifier = Modifier.padding(vertical = PiSpace.x1)) }
            installedSkills.forEach { skill ->
              item(key = "installed-${skill.name}") {
                InstalledSkillRow(skill = skill, onShare = { onShareSkill(skill.name) })
              }
            }
            item(key = "market-label") { PiLabel("MARKETPLACE", color = PiSecondary, modifier = Modifier.padding(vertical = PiSpace.x1)) }
          }
          if (state.listings.skills.isEmpty()) item(key = "empty") { ListNote("No skill templates. Import one to start.") }
          state.listings.skills.forEach { skill ->
            item(key = skill.id) {
              MarketplaceRow(
                title = "/${skill.name}",
                badge = null,
                detail = skill.description.ifBlank { "A playbook any bot follows automatically." },
                meta = MarketplaceReducer.sourceLabel(skill.source),
                onOpen = { onSelect(skill.id) },
              )
            }
          }
        }
        MarketplaceTab.Extensions -> {
          if (mcp.servers.isNotEmpty()) {
            item(key = "installed-label") { PiLabel("INSTALLED", color = PiSecondary, modifier = Modifier.padding(vertical = PiSpace.x1)) }
            mcp.servers.forEach { server ->
              item(key = "installed-${server.id}") {
                Column(Modifier.fillMaxWidth().padding(vertical = PiSpace.x1)) {
                  Text(server.name, style = PiType.Ui, color = PiForeground)
                  Text(McpUiReducer.statusLine(server), style = PiType.Meta, color = PiSecondary)
                }
                PiRule()
              }
            }
            item(key = "market-label") { PiLabel("MARKETPLACE", color = PiSecondary, modifier = Modifier.padding(vertical = PiSpace.x1)) }
          }
          if (state.listings.extensions.isEmpty()) {
            item(key = "empty") {
              ListNote("No extension presets. A preset is a name and an https URL for a Streamable-HTTP MCP server — connected in Settings → MCP after installing, never credentialed in the template.")
            }
          }
          state.listings.extensions.forEach { extension ->
            item(key = extension.id) {
              MarketplaceRow(
                title = extension.name,
                badge = null,
                detail = extension.description.ifBlank { extension.url },
                meta = MarketplaceReducer.sourceLabel(extension.source),
                onOpen = { onSelect(extension.id) },
              )
            }
          }
        }
      }
      state.listings.errors.forEach { error ->
        item(key = "error-$error") { ListNote(error, error = true) }
      }
      if (!state.loading) {
        item(key = "foot") {
          ListNote("On this phone: templates install locally — no downloads, no server, no Computer Use.")
        }
      }
    }
  }
}

@Composable
private fun MarketplaceDetail(
  state: MarketplaceState,
  installedSkills: List<CommandRow>,
  mcp: McpState,
  onClose: () -> Unit,
  onInstall: (kind: String, id: String) -> Unit,
  onShareSkill: (String) -> Unit,
) {
  val agent = MarketplaceReducer.selectedAgent(state)
  val skill = MarketplaceReducer.selectedSkill(state)
  val extension = MarketplaceReducer.selectedExtension(state)
  Column(Modifier.fillMaxSize()) {
    Row(
      Modifier.fillMaxWidth().padding(horizontal = PiSpace.Screen, vertical = PiSpace.x1),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text("Back to list", style = PiType.UiSmall, color = PiAccent, modifier = Modifier.clickable(role = Role.Button) { onClose() })
    }
    PiRule()
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = PiSpace.Screen)) {
      when {
        agent != null -> {
          DetailTitle(agent.name, badge = if (agent.isChiefOfStaff) "Chief of Staff" else null)
          DetailLine(agent.role.ifBlank { "A teammate with its own job and chat." })
          DetailMeta("Installs as a bot · ${BotListReducer.approvalLabel(agent.approvalMode)} · ${MarketplaceReducer.sourceLabel(agent.source)}")
          if (agent.instructions.isNotBlank()) {
            DetailHeading("What it is told")
            DetailBody(agent.instructions)
          }
          if (agent.skills.isNotEmpty()) {
            DetailHeading("Skills it brings")
            agent.skills.forEach { embedded ->
              Text("/${embedded.name}", style = PiType.UiSmall, color = PiForeground)
              if (embedded.description.isNotBlank()) DetailLine(embedded.description)
            }
          }
          Spacer(Modifier.height(PiSpace.x2))
          InstallButton(enabled = !state.busy, label = "Install agent") { onInstall("agent", agent.id) }
        }
        skill != null -> {
          DetailTitle("/${skill.name}")
          if (skill.description.isNotBlank()) DetailLine(skill.description)
          DetailMeta("${MarketplaceReducer.sourceLabel(skill.source)} · applies automatically when the work matches")
          DetailHeading("The playbook")
          DetailBody(skill.instructions.ifBlank { "No instructions." })
          Spacer(Modifier.height(PiSpace.x2))
          if (installedSkills.any { it.name == skill.name }) {
            InstallButton(enabled = !state.busy, label = "Share installed copy") { onShareSkill(skill.name) }
          } else {
            InstallButton(enabled = !state.busy, label = "Install skill") { onInstall("skill", skill.id) }
          }
        }
        extension != null -> {
          DetailTitle(extension.name)
          if (extension.description.isNotBlank()) DetailLine(extension.description)
          DetailMeta(MarketplaceReducer.sourceLabel(extension.source))
          DetailHeading("Server")
          DetailBody(extension.url.ifBlank { "No URL." })
          DetailLine("Stored, never connected and never credentialed here. Add auth in Settings → MCP, then connect — Android still refuses plain http without a TLS tunnel.")
          Spacer(Modifier.height(PiSpace.x2))
          if (mcp.servers.any { it.name == extension.name }) {
            DetailLine("Already added — see it in Settings → MCP.")
          } else {
            InstallButton(enabled = !state.busy, label = "Add extension") { onInstall("extension", extension.id) }
          }
        }
        else -> ListNote("That listing is gone — the catalog changed under it.")
      }
      Spacer(Modifier.height(PiSpace.x4))
    }
  }
}

@Composable
private fun MarketplaceRow(title: String, badge: String?, detail: String, meta: String, onOpen: () -> Unit) {
  Column(
    Modifier
      .fillMaxWidth()
      .heightIn(min = PiGeometry.Row)
      .clickable(role = Role.Button) { onOpen() }
      .padding(vertical = PiSpace.x2),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(title, style = PiType.Ui, color = PiForeground, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
      if (badge != null) StatusTag(badge.uppercase(), PiAccent, Modifier.padding(start = PiSpace.x2))
    }
    if (detail.isNotBlank()) {
      Text(detail, style = PiType.Meta, color = PiSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Text(meta, style = PiType.Meta, color = PiSecondary)
  }
  PiRule()
}

@Composable
private fun InstalledSkillRow(skill: CommandRow, onShare: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().padding(vertical = PiSpace.x2),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      Text("/${skill.name}", style = PiType.Ui, color = PiForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
      if (skill.description.isNotBlank()) {
        Text(skill.description, style = PiType.Meta, color = PiSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
    }
    Text("Share", style = PiType.UiSmall, color = PiAccent, modifier = Modifier.clickable(role = Role.Button) { onShare() })
  }
  PiRule()
}

@Composable
private fun ListNote(text: String, error: Boolean = false) {
  Text(
    text,
    style = PiType.Meta,
    color = if (error) PiError else PiSecondary,
    modifier = Modifier.padding(vertical = PiSpace.x2),
  )
  PiRule()
}

@Composable
private fun DetailTitle(text: String, badge: String? = null) {
  Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = PiSpace.x2)) {
    Text(text, style = PiType.BodySmall, color = PiForeground, modifier = Modifier.weight(1f))
    if (badge != null) StatusTag(badge.uppercase(), PiAccent, Modifier.padding(start = PiSpace.x2))
  }
}

@Composable
private fun DetailHeading(text: String) {
  PiLabel(text.uppercase(), color = PiSecondary, modifier = Modifier.padding(top = PiSpace.x3, bottom = PiSpace.x1))
}

@Composable
private fun DetailLine(text: String) {
  Text(text, style = PiType.BodySmall, color = PiSecondary, modifier = Modifier.padding(top = PiSpace.x1))
}

@Composable
private fun DetailMeta(text: String) {
  Text(text, style = PiType.Meta, color = PiSecondary, modifier = Modifier.padding(top = PiSpace.x1))
}

@Composable
private fun DetailBody(text: String) {
  Text(text, style = PiType.BodySmall, color = PiForeground, modifier = Modifier.padding(top = PiSpace.x1))
}

@Composable
private fun InstallButton(enabled: Boolean, label: String, onClick: () -> Unit) {
  TextButton(enabled = enabled, onClick = onClick) {
    Text(label, color = PiForeground)
  }
}
