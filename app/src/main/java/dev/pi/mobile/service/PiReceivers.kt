package dev.pi.mobile.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.pi.mobile.jobs.AlwaysOn

/**
 * The two ways the phone can ask for work while nothing is open.
 *
 * [PiBootReceiver] brings the always-on service back after a reboot or an app update — without it,
 * "always on" would mean "until the next restart". [JobAlarmReceiver] is the clock: it fires for the
 * soonest job and starts the service again if Android reclaimed it while idle.
 *
 * Both only start the service. Whether anything runs is the daemon's decision, and it re-reads the
 * job file at that moment, so a stale alarm can never run a job that was deleted.
 */
class PiBootReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent?) {
    when (intent?.action) {
      Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
        if (!AlwaysOn.isEnabled(context)) return
        PiService.start(context)
      }
    }
  }
}

class JobAlarmReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent?) {
    if (!AlwaysOn.isEnabled(context)) return
    PiService.start(context)
  }
}
