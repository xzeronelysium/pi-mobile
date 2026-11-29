package dev.pi.mobile

/**
 * Every drawable in the chrome, in one place, so a resource rename cannot half-apply.
 *
 * The glyphs are supplied artwork: transparent, drawn at the size the caller asks for, never
 * given a tile or a background of their own.
 */
internal object PiIcons {
  val logo = R.drawable.pi_logo
  val history = R.drawable.history_icon
  val chevron = R.drawable.chevron_up
  val send = R.drawable.send_arrow_circle
  val stop = R.drawable.stop_circle
  val plus = R.drawable.plus_icon
  val settings = R.drawable.settings_icon
  val close = R.drawable.close_icon
  val check = R.drawable.check_icon
  val back = R.drawable.back_icon
  val attach = R.drawable.attach_icon
  /** A two-by-two grid of teammates, used by the bottom bar. */
  val team = R.drawable.team_icon
  /** Three dots: the one door to everything that is not on the surface right now. */
  val more = R.drawable.more_icon
}
