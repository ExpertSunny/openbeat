package onl.sunny.openbeat

import android.app.Application
import onl.sunny.openbeat.ble.WatchManager
import onl.sunny.openbeat.stats.ProfileStore
import onl.sunny.openbeat.stats.StatsStore
import onl.sunny.openbeat.ui.FaceStore

class OpenBeatApp : Application() {
    val stats by lazy { StatsStore(this) }
    val profile by lazy { ProfileStore(this) }
    val faces by lazy { FaceStore(this) }
    val watchManager by lazy { WatchManager(this, stats) }
}