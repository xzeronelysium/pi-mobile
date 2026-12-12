package dev.pi.mobile.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import dev.pi.mobile.FlatField
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiGeometry
import dev.pi.mobile.theme.PiEmptyState
import dev.pi.mobile.theme.PiInlineError
import dev.pi.mobile.theme.PiRule
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType
import androidx.compose.ui.res.stringResource
import dev.pi.mobile.R

/**
 * The command surfaces: the composer's skills-only autocomplete, and the sheets behind the
 * Workspace sheet — Templates (insert-only), Extensions (run locally, with arguments) and MCP
 * servers.
 *
 * Every list bounds its own height and scrolls; none of them truncates the catalog. Each row shows
 * its invocation and one line of description, and selecting a row writes a draft — nothing here
 * runs a command or sends anything.
 */

/** Prompt templates: insert into the composer only. Send runs it as an ordinary model turn. */
@Composable
internal fun TemplatesSheet(
  rows: List<CommandRow>,
  query: String,
  onQuery: (String) -> Unit,
  onInsert: (CommandRow) -> Unit,
) {
  val insertLabel = stringResource(R.string.insert)
  SheetSection(
    title = stringResource(R.string.templates),
    note = stringResource(R.string.templates_note),
    query = query,
    onQuery = onQuery,
    placeholder = stringResource(R.string.filter_templates),
    empty = stringResource(R.string.no_templates),
    rows = rows,
    rowDetail = { ComposerSkillUiPolicy.oneLineDescription(it) },
    trailing = { insertLabel },
    onRow = onInsert,
  )
}

/** App commands: searchable, with the arguments field the row's own hint describes. */
@Composable
internal fun ExtensionsSheet(
  rows: List<CommandRow>,
  query: String,
  busy: Boolean,
  notice: String?,
  onQuery: (String) -> Unit,
  onRun: (CommandRow, String) -> Unit,
) {
  var selected by remember { mutableStateOf<CommandRow?>(null) }
  var arguments by remember { mutableStateOf("") }
  Column(Modifier.fillMaxSize().padding(horizontal = PiSpace.Screen)) {
    SectionTitle(stringResource(R.string.extensions))
    SectionNote(stringResource(R.string.extensions_note))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      Text(
        "${rows.size} command${if (rows.size == 1) "" else "s"} · searchable by name or description",
        color = PiSecondary,
        style = PiType.Micro,
      )
    }
    FlatField(query, onQuery, placeholder = stringResource(R.string.search_extensions))
    notice?.let { SectionNote(it) }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
      if (rows.isEmpty()) {
        PiEmptyState(
          headline = stringResource(R.string.no_commands_headline),
          detail = stringResource(R.string.no_commands),
          compact = true,
          modifier = Modifier.padding(vertical = PiSpace.x4),
        )
      }
      for (row in rows) {
        val isSelected = selected?.name == row.name
        Column(
          Modifier
            .fillMaxWidth()
            .heightIn(min = PiSpace.Row)
            .clickable { selected = row; arguments = "" }
            .padding(vertical = PiSpace.x1),
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
              ComposerSkillUiPolicy.displayTitle(row),
              color = PiForeground,
              style = PiType.Meta,
              modifier = Modifier.weight(1f),
            )
            Text(
              if (isSelected) ")" else " ",
              color = PiSecondary,
              style = PiType.Meta,
            )
          }
          val detail = ComposerSkillUiPolicy.oneLineDescription(row)
          if (detail.isNotBlank()) {
            Text(detail, color = PiSecondary, style = PiType.Micro, maxLines = 2, overflow = TextOverflow.Ellipsis)
          }
        }
      }
      Spacer(Modifier.height(PiSpace.x1))
    }
    selected?.let { row ->
      FlatField(arguments, { arguments = it }, placeholder = row.argumentHint.ifBlank { stringResource(R.string.arguments_optional) })
      Text(
        ResourceCatalogUi.extensionDraft(row, arguments),
        color = PiSecondary,
        style = PiType.Micro,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        if (busy) stringResource(R.string.busy) else stringResource(R.string.run),
        color = if (busy) PiSecondary else PiForeground,
        style = PiType.Meta,
        modifier = Modifier
          .clickable(enabled = !busy) { onRun(row, arguments) }
          .padding(vertical = PiSpace.x2),
      )
    } ?: Spacer(Modifier.height(PiSpace.x2))
  }
}

/**
 * MCP servers over HTTP. A server is connected only when it really connected: a failure keeps its
 * own reason, offers no tools, and says so here instead of showing a configured server as working.
 */
@Composable
internal fun McpSheet(
  state: McpState,
  busy: Boolean,
  query: String,
  onQuery: (String) -> Unit,
  onDraftName: (String) -> Unit,
  onDraftUrl: (String) -> Unit,
  onAdd: () -> Unit,
  onRemove: (String) -> Unit,
  onConnect: (String) -> Unit,
  onDisconnect: (String) -> Unit,
  onRefresh: () -> Unit,
) {
  Column(Modifier.fillMaxSize().padding(horizontal = PiSpace.Screen)) {
    SectionTitle(stringResource(R.string.mcp_servers))
    Text(
      McpUiReducer.summary(state),
      color = PiSecondary,
      style = PiType.Micro,
    )
    SectionNote(stringResource(R.string.mcp_note))
    for (error in state.errors) SectionNote(error, error = true)
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
      for (server in state.servers) {
        Row(Modifier.fillMaxWidth().padding(top = PiSpace.x1), verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f)) {
            Text(server.name, color = PiForeground, style = PiType.Meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(McpUiReducer.statusLine(server), color = PiSecondary, style = PiType.Micro, maxLines = 2)
            Text(server.url, color = PiSecondary, style = PiType.Micro, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (server.plaintext) SectionNote(McpUiReducer.PLAINTEXT_NOTE)
          }
          Column {
            if (McpUiReducer.canConnect(state, server, busy)) {
              Text(stringResource(R.string.connect_lower), color = PiForeground, style = PiType.Micro, modifier = Modifier.clickable { onConnect(server.id) }.padding(horizontal = PiSpace.x1, vertical = PiSpace.x1))
            }
            if (McpUiReducer.canDisconnect(busy, server)) {
              Text(stringResource(R.string.disconnect), color = PiForeground, style = PiType.Micro, modifier = Modifier.clickable { onDisconnect(server.id) }.padding(horizontal = PiSpace.x1, vertical = PiSpace.x1))
            }
            if (!busy) {
              Text(stringResource(R.string.remove), color = PiError, style = PiType.Micro, modifier = Modifier.clickable { onRemove(server.id) }.padding(horizontal = PiSpace.x1, vertical = PiSpace.x1))
            }
          }
        }
        PiRule()
      }
      if (state.servers.isEmpty()) {
        PiEmptyState(
          headline = stringResource(R.string.no_servers),
          detail = stringResource(R.string.nothing_configured),
          compact = true,
          modifier = Modifier.padding(vertical = PiSpace.x4),
        )
      }
      Spacer(Modifier.height(PiSpace.x2))
    }
    FlatField(state.draftName, onDraftName, placeholder = stringResource(R.string.server_name))
    FlatField(state.draftUrl, onDraftUrl, placeholder = "https://host/path/mcp")
    McpUiReducer.addError(state)?.let { SectionNote(it, error = true) }
    Row(horizontalArrangement = Arrangement.spacedBy(PiSpace.x4)) {
      Text(
        stringResource(R.string.save_server),
        color = if (McpUiReducer.addError(state) == null && !busy) PiForeground else PiSecondary,
        style = PiType.Meta,
        modifier = Modifier
          .clickable(enabled = McpUiReducer.addError(state) == null && !busy) { onAdd() }
          .padding(vertical = PiSpace.x2),
      )
      Text(stringResource(R.string.refresh_lower), color = PiSecondary, style = PiType.Meta, modifier = Modifier.clickable(enabled = !busy) { onRefresh() }.padding(vertical = PiSpace.x2))
    }
    SectionTitle(stringResource(R.string.tools_offered))
    FlatField(query, onQuery, placeholder = stringResource(R.string.search_tools))
    val rows = McpUiReducer.toolRows(state, query)
    if (rows.isEmpty()) {
      PiEmptyState(
        headline = stringResource(R.string.no_tools),
        detail = if (state.servers.any { it.state == McpConnectionState.Connected }) {
          stringResource(R.string.no_tool_match)
        } else {
          stringResource(R.string.connect_for_tools)
        },
        compact = true,
        modifier = Modifier.padding(vertical = PiSpace.x2),
      )
    }
    Column(Modifier.fillMaxWidth().heightIn(max = PiSpace.SheetMax).verticalScroll(rememberScrollState())) {
      for ((server, tool) in rows) {
        Column(Modifier.fillMaxWidth().padding(vertical = PiSpace.Hairline)) {
          Text(tool.name, color = PiForeground, style = PiType.Micro, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(stringResource(R.string.tool_row, server.name, tool.tool), color = PiSecondary, style = PiType.Micro)
          if (tool.description.isNotBlank()) {
            Text(tool.description, color = PiSecondary, style = PiType.Micro, maxLines = 2, overflow = TextOverflow.Ellipsis)
          }
        }
      }
    }
    Spacer(Modifier.height(PiSpace.x2))
  }
}

// --------------------------------------------------------------------------- local chrome

/** A shared sheet body: title, note, search field, a bounded scrolling list, then the trailing label. */
@Composable
private fun SheetSection(
  title: String,
  note: String,
  query: String,
  onQuery: (String) -> Unit,
  placeholder: String,
  empty: String,
  rows: List<CommandRow>,
  rowDetail: (CommandRow) -> String,
  trailing: (CommandRow) -> String,
  onRow: (CommandRow) -> Unit,
) {
  Column(Modifier.fillMaxSize().padding(horizontal = PiSpace.Screen)) {
    SectionTitle(title)
    SectionNote(note)
    FlatField(query, onQuery, placeholder = placeholder)
    Text(
      "${rows.size} row${if (rows.size == 1) "" else "s"}",
      color = PiSecondary,
      style = PiType.Micro,
    )
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
      if (rows.isEmpty()) {
        PiEmptyState(
          headline = stringResource(R.string.nothing_here),
          detail = empty,
          compact = true,
          modifier = Modifier.padding(vertical = PiSpace.x4),
        )
      }
      for (row in rows) {
        Row(
          Modifier
            .fillMaxWidth()
            .heightIn(min = PiSpace.Row)
            .clickable { onRow(row) }
            .padding(vertical = PiSpace.x1),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(Modifier.weight(1f)) {
            Text(
              ComposerSkillUiPolicy.displayTitle(row),
              color = PiForeground,
              style = PiType.Meta,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            val detail = rowDetail(row)
            if (detail.isNotBlank()) {
              Text(detail, color = PiSecondary, style = PiType.Micro, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (row.argumentHint.isNotBlank()) {
              Text(row.argumentHint, color = PiSecondary, style = PiType.Micro, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
          Text(trailing(row), color = PiSecondary, style = PiType.Micro)
        }
      }
      Spacer(Modifier.height(PiSpace.x2))
    }
  }
}

@Composable
private fun SectionTitle(text: String) {
  Box(Modifier.fillMaxWidth().padding(top = PiSpace.x1, bottom = PiSpace.x1)) {
    Text(text, color = PiForeground, style = PiType.Header)
  }
  PiRule()
}

@Composable
private fun SectionNote(text: String, error: Boolean = false) {
  if (error) {
    PiInlineError(text, modifier = Modifier.padding(vertical = PiGeometry.Rule))
  } else {
    Text(
      text,
      color = PiSecondary,
      style = PiType.Micro,
      modifier = Modifier.fillMaxWidth().padding(vertical = PiGeometry.Rule),
    )
  }
}

/** The transcript's skill badge line: the invocation, never the expansion. */
@Composable
internal fun SkillBadgeLine(invocation: String, color: androidx.compose.ui.graphics.Color = PiSecondary) {
  Text(
    stringResource(R.string.skill_badge, invocation),
    color = color,
    style = PiType.Micro,
    fontWeight = FontWeight.Normal,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = Modifier.fillMaxWidth(),
  )
}
