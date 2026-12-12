package dev.pi.mobile

/**
 * Every drawable in the chrome, in one place, so a resource rename cannot half-apply.
 *
 * One cohesive set: 24 dp viewport, 1.8 stroke, round caps, caller-tinted. One meaning, one glyph.
 * `logo` is the pi-bot mark — monochrome by construction, tinted with the foreground ink in-app
 * and rendered in accent gold on the launcher.
 */
internal object PiIcons {
  val logo = R.drawable.pi_mark_editorial
  val history = R.drawable.history_icon
  val chevron = R.drawable.chevron_up
  val send = R.drawable.send_arrow_circle
  /** The arrow alone, for the filled send circle. */
  val sendArrow = R.drawable.send_arrow
  val stop = R.drawable.stop_circle
  /** The square alone, for the filled stop circle. */
  val stopSquare = R.drawable.stop_square
  val plus = R.drawable.plus_icon
  val settings = R.drawable.settings_icon
  val close = R.drawable.close_icon
  val check = R.drawable.check_icon
  val back = R.drawable.back_icon
  val attach = R.drawable.attach_icon
  /** A two-by-two grid of teammates: the first place in the bottom bar. */
  val team = R.drawable.team_icon
  /** Three dots: the one door to everything that is not on the surface right now. */
  val more = R.drawable.more_icon
  /** A stack of layers: the model picker, and nothing else. */
  val model = R.drawable.model_icon
  /** A pencil: edit/about, and nothing else. */
  val edit = R.drawable.edit_icon
}
