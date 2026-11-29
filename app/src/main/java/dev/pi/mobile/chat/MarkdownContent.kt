package dev.pi.mobile.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pi.mobile.theme.Mono
import dev.pi.mobile.theme.PiAccent
import dev.pi.mobile.theme.PiCodeSurface
import dev.pi.mobile.theme.PiError
import dev.pi.mobile.theme.PiForeground
import dev.pi.mobile.theme.PiHairline
import dev.pi.mobile.theme.PiMuted
import dev.pi.mobile.theme.PiSecondary
import dev.pi.mobile.theme.PiSpace
import dev.pi.mobile.theme.PiType
import dev.pi.mobile.theme.Sans
import kotlinx.coroutines.delay
import androidx.compose.ui.res.stringResource
import dev.pi.mobile.R

// The transcript's ink is the chrome's ink; no local greys. #737373 failed AA and made metadata
// the loudest thing on the page.

private const val COLLAPSED_CODE_LINES = 24
private val TableColumnGap = 12.dp

/** Renders assistant markdown: headings, emphasis, links, nested lists, quotes, tables and code. */
@Composable
fun MarkdownContent(source: String, modifier: Modifier = Modifier) {
  val blocks = remember(source) { MarkdownParser.parse(source) }
  SelectionContainer {
    Column(modifier.fillMaxWidth()) {
      MarkdownBlocks(blocks)
    }
  }
}

@Composable
private fun MarkdownBlocks(
  blocks: List<MdBlock>,
  modifier: Modifier = Modifier,
  muted: Boolean = false,
  compact: Boolean = false,
  depth: Int = 0,
) {
  Column(
    modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
  ) {
    blocks.forEach { block -> MarkdownBlock(block, muted, compact, depth) }
  }
}

@Composable
private fun MarkdownBlock(block: MdBlock, muted: Boolean, compact: Boolean, depth: Int) {
  when (block) {
    is MdBlock.Heading -> {
      // Markdown has its own scale: a heading inside prose is not a chrome role, so it is sized
      // here (four steps, with their own leading) rather than borrowed from PiType.
      val size = when (block.level) {
        1 -> 20.sp
        2 -> 17.sp
        3 -> 15.sp
        else -> 13.sp
      }
      val line = when (block.level) {
        1 -> 27.sp
        2 -> 24.sp
        3 -> 21.sp
        else -> 19.sp
      }
      MarkdownInlineText(
        block.inlines,
        color = if (muted) PiSecondary else PiForeground,
        fontSize = size,
        lineHeight = line,
        fontWeight = FontWeight.SemiBold,
        fontFamily = Sans,
        modifier = Modifier
          .semantics { heading() }
          .padding(top = if (compact) 2.dp else if (block.level <= 2) 6.dp else 2.dp),
      )
    }
    is MdBlock.Paragraph -> MarkdownInlineText(
      block.inlines,
      color = if (muted) PiSecondary else PiForeground,
      fontSize = PiType.Prose.fontSize,
      lineHeight = PiType.Prose.lineHeight,
      fontStyle = if (muted) FontStyle.Italic else null,
      fontFamily = Sans,
    )
    is MdBlock.Quote -> Box(
      Modifier
        .fillMaxWidth()
        .drawBehind {
          drawRect(color = PiHairline, topLeft = Offset.Zero, size = Size(2.dp.toPx(), size.height))
        },
    ) {
      Box(Modifier.padding(start = 12.dp)) {
        MarkdownBlocks(block.blocks, muted = true, compact = true, depth = depth)
      }
    }
    is MdBlock.ListBlock -> MarkdownList(block, muted, depth)
    is MdBlock.CodeFence -> MarkdownCodeBlock(block)
    is MdBlock.Table -> MarkdownTable(block, muted)
    is MdBlock.ThematicBreak -> HorizontalDivider(
      color = PiHairline,
      modifier = Modifier.padding(vertical = 4.dp),
    )
  }
}

@Composable
private fun MarkdownList(block: MdBlock.ListBlock, muted: Boolean, depth: Int) {
  val lastNumber = block.start + (block.items.size - 1).coerceAtLeast(0)
  val digits = lastNumber.toString().length
  val gutter = if (block.ordered) {
    val digitWidth = with(LocalDensity.current) { (PiType.Body.fontSize * 0.62f).toDp() }
    digitWidth * digits + 8.dp
  } else {
    16.dp
  }
  Column(
    Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(if (muted) 2.dp else 4.dp),
  ) {
    block.items.forEachIndexed { index, item ->
      Row(Modifier.fillMaxWidth()) {
        Box(
          Modifier
            .width(gutter)
            .padding(top = if (item.task != null) 5.dp else 2.dp),
          contentAlignment = if (block.ordered) Alignment.TopEnd else Alignment.TopStart,
        ) {
          when {
            item.task != null -> TaskCheckbox(done = item.task == MdTask.DONE)
            block.ordered -> Text(
              "${block.start + index}.",
              color = PiSecondary,
              fontSize = PiType.Body.fontSize,
              lineHeight = PiType.Body.lineHeight,
              fontFamily = Mono,
              textAlign = TextAlign.End,
              modifier = Modifier.fillMaxWidth(),
            )
            else -> Text(
              bulletFor(depth),
              color = PiSecondary,
              fontSize = PiType.Body.fontSize,
              lineHeight = PiType.Body.lineHeight,
              fontFamily = Mono,
            )
          }
        }
        Spacer(Modifier.width(6.dp))
        MarkdownBlocks(
          item.blocks,
          muted = muted,
          compact = true,
          depth = depth + 1,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

private fun bulletFor(depth: Int): String = when (depth % 3) {
  0 -> "•"
  1 -> "◦"
  else -> "▪"
}

@Composable
private fun TaskCheckbox(done: Boolean) {
  val taskLabel = stringResource(R.string.task)
  Box(
    Modifier
      .size(13.dp)
      .semantics(mergeDescendants = true) {
        contentDescription = taskLabel
        role = Role.Checkbox
        toggleableState = if (done) ToggleableState.On else ToggleableState.Off
      }
      .border(PiSpace.Hairline, if (done) PiAccent else PiSecondary, RectangleShape),
    contentAlignment = Alignment.Center,
  ) {
    if (done) {
      Text(
        "✓",
        color = PiAccent,
        modifier = Modifier.clearAndSetSemantics {},
        fontSize = 9.sp,
        lineHeight = 9.sp,
        fontFamily = Mono,
      )
    }
  }
}

/**
 * The reader's expansion choice for one code fence, tagged with the code and language it was made
 * on. [updated] re-tags that choice for the fence as it streams: it survives an append (including
 * the terminal newline a closing fence consumes) and is dropped when the snippet is rewritten.
 */
internal data class MarkdownCodeUiState(
  val code: String,
  val language: String,
  val expanded: Boolean = false,
) {
  fun updated(code: String, language: String): MarkdownCodeUiState =
    MarkdownCodeUiState(
      code,
      language,
      // Closing a streamed fence consumes the final empty source line. Its parsed code can
      // therefore lose one terminal newline without representing a rewrite of the snippet.
      expanded = expanded && language == this.language && (
        code.startsWith(this.code) || (this.code.endsWith('\n') && code == this.code.dropLast(1))
      ),
    )
}

@Composable
private fun MarkdownCodeBlock(block: MdBlock.CodeFence) {
  val clipboard = LocalClipboardManager.current
  var copied by remember(block.code) { mutableStateOf(false) }
  // The reader's choice, remembered as the fence it was made on. It survives the code's streamed
  // appends and is dropped when the snippet is rewritten or another fence takes this slot. The
  // projection below is pure: nothing is written during composition.
  var choice by remember { mutableStateOf<MarkdownCodeUiState?>(null) }
  val codeState = choice?.updated(block.code, block.language)
    ?: MarkdownCodeUiState(block.code, block.language)
  val lines = remember(block.code) { block.code.split('\n') }
  val collapsed = !codeState.expanded && lines.size > COLLAPSED_CODE_LINES
  val visible = remember(block.code, collapsed) {
    if (collapsed) lines.take(COLLAPSED_CODE_LINES).joinToString("\n") else block.code
  }
  val annotated = remember(visible, block.language) {
    val tokens = CodeHighlight.tokenize(visible, block.language)
    buildAnnotatedString {
      append(visible)
      tokens.forEach { token -> addStyle(codeTokenStyle(token.kind), token.start, token.end) }
    }
  }
  LaunchedEffect(copied) {
    if (copied) {
      delay(1500)
      copied = false
    }
  }

  Column(
    Modifier
      .fillMaxWidth()
      .clip(RectangleShape)
      .background(PiCodeSurface)
      .border(PiSpace.Hairline, PiHairline, RectangleShape),
  ) {
    DisableSelection {
      Row(
        Modifier
          .fillMaxWidth()
          .padding(start = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          block.language.ifBlank { stringResource(R.string.code) },
          style = PiType.Meta,
          color = PiSecondary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Box(
          Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .clip(RectangleShape)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.copy_code)) {
              clipboard.setText(AnnotatedString(block.code))
              copied = true
            }
            .padding(horizontal = 10.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            if (copied) stringResource(R.string.copied) else stringResource(R.string.copy),
            style = PiType.Meta,
            color = if (copied) PiAccent else PiSecondary,
          )
        }
      }
    }
    Box(
      Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState())
        .padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 8.dp),
    ) {
      Text(
        annotated,
        style = PiType.Code.copy(color = PiForeground),
        softWrap = false,
      )
    }
    if (lines.size > COLLAPSED_CODE_LINES) {
      HorizontalDivider(color = PiHairline)
      DisableSelection {
        Box(
          Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button) { choice = codeState.copy(expanded = !codeState.expanded) }
            .padding(horizontal = 10.dp),
          contentAlignment = Alignment.CenterStart,
        ) {
          Text(
            if (collapsed) {
              pluralStringResource(R.plurals.show_all_lines, lines.size, lines.size)
            } else {
              stringResource(R.string.collapse)
            },
            style = PiType.Meta,
            color = PiAccent,
          )
        }
      }
    }
  }
}

private fun codeTokenStyle(kind: CodeTokenKind): SpanStyle = when (kind) {
  CodeTokenKind.KEYWORD -> SpanStyle(color = PiForeground, fontWeight = FontWeight.SemiBold)
  CodeTokenKind.TYPE -> SpanStyle(color = PiSecondary)
  CodeTokenKind.STRING -> SpanStyle(color = PiAccent)
  CodeTokenKind.COMMENT -> SpanStyle(color = PiMuted, fontStyle = FontStyle.Italic)
  CodeTokenKind.NUMBER -> SpanStyle(color = PiSecondary)
  CodeTokenKind.META -> SpanStyle(color = PiMuted)
  CodeTokenKind.ADDED -> SpanStyle(color = PiAccent)
  CodeTokenKind.REMOVED -> SpanStyle(color = PiError)
}

@Composable
private fun MarkdownTable(block: MdBlock.Table, muted: Boolean) {
  val columnCount = maxOf(
    block.headers.size,
    block.rows.maxOfOrNull { it.size } ?: 0,
  ).coerceAtLeast(1)
  val widths = remember(block) { columnWidths(block, columnCount) }
  val totalWidth = widths.fold(0.dp) { total, width -> total + width } +
    TableColumnGap * (columnCount - 1)
  val scroll = rememberScrollState()

  Column(
    Modifier
      .fillMaxWidth()
      .horizontalScroll(scroll),
  ) {
    Column(Modifier.width(totalWidth).padding(vertical = 2.dp)) {
      MarkdownTableRow(block.headers, widths, block.alignments, header = true, muted = muted)
      HorizontalDivider(color = PiHairline, modifier = Modifier.padding(vertical = 6.dp))
      block.rows.forEachIndexed { index, row ->
        MarkdownTableRow(row, widths, block.alignments, header = false, muted = muted)
        if (index < block.rows.lastIndex) {
          HorizontalDivider(
            color = PiHairline,
            modifier = Modifier.padding(vertical = 4.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun MarkdownTableRow(
  cells: List<String>,
  widths: List<Dp>,
  alignments: List<MdAlign>,
  header: Boolean,
  muted: Boolean,
) {
  Row(horizontalArrangement = Arrangement.spacedBy(TableColumnGap)) {
    widths.forEachIndexed { column, width ->
      val cell = cells.getOrElse(column) { "" }
      val inlines = remember(cell) { MarkdownParser.parseInlines(cell) }
      Box(Modifier.width(width).padding(vertical = if (header) 0.dp else 3.dp)) {
        MarkdownInlineText(
          inlines,
          color = if (muted) PiSecondary else PiForeground,
          fontSize = 12.sp,
          lineHeight = 17.sp,
          fontWeight = if (header) FontWeight.SemiBold else null,
          textAlign = when (alignments.getOrElse(column) { MdAlign.START }) {
            MdAlign.START -> TextAlign.Start
            MdAlign.CENTER -> TextAlign.Center
            MdAlign.END -> TextAlign.End
          },
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }
  }
}

private fun columnWidths(block: MdBlock.Table, columns: Int): List<Dp> =
  (0 until columns).map { column ->
    val widest = maxOf(
      block.headers.getOrNull(column)?.let(::displayWidth) ?: 0,
      block.rows.maxOfOrNull { displayWidth(it.getOrNull(column).orEmpty()) } ?: 0,
    )
    (widest.coerceIn(3, 28) * 7 + 14).dp
  }

/** Approximate visual width of a cell: strip inline markers, count wide glyphs twice. */
private fun displayWidth(raw: String): Int {
  val plain = raw
    .replace(Regex("""!?\[([^\]]*)\]\([^)]*\)"""), "\$1")
    .replace(Regex("""[`*_~]"""), "")
  var width = 0
  for (c in plain) {
    width += if (c.code >= 0x1100 && (
      c.code <= 0x115F ||
        c.code in 0x2E80..0xA4CF ||
        c.code in 0xAC00..0xD7A3 ||
        c.code in 0xF900..0xFAFF ||
        c.code in 0xFE30..0xFE6F ||
        c.code in 0xFF00..0xFF60 ||
        c.code in 0xFFE0..0xFFE6
      )
    ) 2 else 1
  }
  return width
}

@Composable
private fun MarkdownInlineText(
  inlines: List<MdInline>,
  modifier: Modifier = Modifier,
  color: Color,
  fontSize: TextUnit,
  lineHeight: TextUnit = fontSize * 1.4f,
  fontWeight: FontWeight? = null,
  fontStyle: FontStyle? = null,
  fontFamily: FontFamily = Mono,
  textAlign: TextAlign? = null,
) {
  val uriHandler = LocalUriHandler.current
  val annotated = remember(inlines, uriHandler) {
    inlineAnnotated(inlines) { url ->
      // Some safe schemes have no installed handler. Keep rendering/selection usable in that case.
      runCatching { uriHandler.openUri(url) }
    }
  }
  Text(
    text = annotated,
    modifier = modifier,
    color = color,
    fontSize = fontSize,
    lineHeight = lineHeight,
    fontWeight = fontWeight,
    fontStyle = fontStyle,
    fontFamily = fontFamily,
    textAlign = textAlign,
  )
}

internal fun inlineAnnotated(
  inlines: List<MdInline>,
  openLink: (String) -> Unit,
): AnnotatedString = buildAnnotatedString {
  fun emit(nodes: List<MdInline>) {
    nodes.forEach { node ->
      when (node) {
        is MdInline.Text -> append(node.value)
        is MdInline.Code -> withStyle(
          SpanStyle(fontFamily = Mono, color = PiForeground, background = PiCodeSurface),
        ) { append(node.value) }
        is MdInline.Strong -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { emit(node.children) }
        is MdInline.Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { emit(node.children) }
        is MdInline.Strikethrough -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
          emit(node.children)
        }
        is MdInline.Break -> append("\n")
        is MdInline.Link -> {
          if (MarkdownParser.isSafeLinkUrl(node.url)) {
            withLink(
              LinkAnnotation.Url(
                node.url,
                TextLinkStyles(
                  style = SpanStyle(textDecoration = TextDecoration.Underline, color = PiAccent),
                  focusedStyle = SpanStyle(background = PiCodeSurface),
                ),
              ) { link ->
                val url = (link as LinkAnnotation.Url).url
                if (MarkdownParser.isSafeLinkUrl(url)) openLink(url)
              },
            ) {
              if (node.label.isEmpty()) append(node.url) else emit(node.label)
            }
          } else if (node.label.isEmpty()) {
            append(node.url)
          } else {
            emit(node.label)
          }
        }
        is MdInline.ImageRef -> withStyle(SpanStyle(color = PiSecondary)) {
          append(if (node.alt.isNotBlank()) "[image: ${node.alt}]" else "[image]")
        }
      }
    }
  }
  emit(inlines)
}
