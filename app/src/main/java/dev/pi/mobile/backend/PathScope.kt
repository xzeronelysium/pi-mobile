package dev.pi.mobile.backend

import java.io.File

/**
 * Whether this file lies at or under [root], comparing canonical paths so a symlink cannot walk the
 * caller out of the tree it was confined to.
 *
 * There is one definition because several adapters enforce the same workspace boundary, and a
 * boundary that disagrees with itself is not a boundary. The trailing separator is what stops
 * `/root-evil` from matching `/root`; the equality arm is what admits the root itself.
 */
internal fun File.isUnder(root: File): Boolean {
  val target = runCatching { canonicalFile }.getOrElse { absoluteFile }
  val base = runCatching { root.canonicalFile }.getOrElse { root.absoluteFile }
  return target.path == base.path || target.path.startsWith(base.path + File.separator)
}
