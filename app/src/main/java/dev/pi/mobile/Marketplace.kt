package dev.pi.mobile

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import dev.pi.mobile.chat.MarketplaceReducer
import java.io.File

// ---------------------------------------------------------------------------
// Marketplace: the local catalog, installs, sharing and side-loads
// ---------------------------------------------------------------------------

/**
 * Re-read the phone-first catalog: bundled seed plus workspace side-loads. The rows arrive as a
 * `marketplace` event; per-file failures ride the same frame and never blank the rest.
 */
internal fun MainActivity.requestMarketplace() {
  marketplace = MarketplaceReducer.markBusy(marketplace)
  runtime?.marketplace()
}

/** Install one listing by the id its catalog row carries. The result arrives as a notice. */
internal fun MainActivity.installMarketplaceListing(kind: String, id: String) {
  if (marketplace.busy) return
  if (runtime == null || !ready) {
    noticeDialog = "The runtime is still starting."
    return
  }
  marketplace = MarketplaceReducer.markBusy(marketplace)
  runtime?.marketplaceInstall(kind, id)
}

/** Share one installed bot as a template file: identity and job only, never its chat or folder. */
internal fun MainActivity.exportMarketplaceAgent(botId: String) {
  if (runtime == null || !ready) {
    noticeDialog = "The runtime is still starting."
    return
  }
  runtime?.marketplaceExportAgent(botId)
}

/** Share one installed skill as a template file for the share sheet. */
internal fun MainActivity.exportMarketplaceSkill(name: String) {
  if (name.isBlank()) return
  if (runtime == null || !ready) {
    noticeDialog = "The runtime is still starting."
    return
  }
  runtime?.marketplaceExportSkill(name)
}

/**
 * Hand an export to the share sheet: one JSON file under the cache, shared by URI. The directory
 * is swept first so a stale export can never be shared twice, and the file name is the runtime's
 * own sanitized one rather than anything the template carried.
 */
internal fun MainActivity.shareMarketplaceExport(filename: String, text: String) {
  if (filename.isBlank() || text.isBlank()) {
    noticeDialog = "Nothing to share."
    return
  }
  try {
    val dir = File(cacheDir, "marketplace-share").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() }
    val safe = filename.substringAfterLast('/').take(96).ifBlank { "template.json" }
    val file = File(dir, safe)
    file.writeText(text)
    val uri: Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
      type = "application/json"
      putExtra(Intent.EXTRA_STREAM, uri)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      putExtra(Intent.EXTRA_SUBJECT, safe)
    }
    startActivity(Intent.createChooser(send, "Share template"))
  } catch (e: Exception) {
    noticeDialog = "Could not share: ${e.message ?: "unknown error"}"
  }
}

/**
 * Take a file the picker handed over, read its bytes and let the runtime validate before anything
 * is written: a file that fails validation is refused with the reason, never half-installed.
 */
internal fun MainActivity.importMarketplaceFile(uri: Uri) {
  if (runtime == null || !ready) {
    noticeDialog = "The runtime is still starting."
    return
  }
  try {
    val name = contentResolver.query(uri, null, null, null, null)?.use { cursor ->
      val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
      if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    } ?: "shared.json"
    val text = contentResolver.openInputStream(uri)?.use { stream ->
      stream.readBytes().toString(Charsets.UTF_8)
    } ?: throw IllegalArgumentException("Could not read the file.")
    if (text.length > 256 * 1024) {
      noticeDialog = "That file is too large to be a template."
      return
    }
    marketplace = MarketplaceReducer.markBusy(marketplace)
    runtime?.marketplaceImport(name, text)
  } catch (e: Exception) {
    noticeDialog = "Could not import: ${e.message ?: "unknown error"}"
  }
}
