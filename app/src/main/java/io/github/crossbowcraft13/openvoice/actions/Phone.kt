package io.github.crossbowcraft13.openvoice.actions

import android.Manifest
import android.app.KeyguardManager
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.ContactsContract.CommonDataKinds.Phone as PhoneNumbers
import android.provider.MediaStore
import android.telephony.SmsManager
import android.view.KeyEvent
import androidx.core.net.toUri
import io.github.crossbowcraft13.openvoice.command.ClockTime
import io.github.crossbowcraft13.openvoice.command.Fuzzy
import io.github.crossbowcraft13.openvoice.command.MediaKey
import io.github.crossbowcraft13.openvoice.command.SettingsPage
import io.github.crossbowcraft13.openvoice.command.VolumeChange
import io.github.crossbowcraft13.openvoice.screen.ScreenControlService

class InstalledApp(val name: String, val component: ComponentName)

data class Contact(val name: String, val number: String)

/** Something the phone would not do, worded so that it can be spoken to the user. */
open class PhoneException(message: String) : Exception(message)

class AppNotFoundException(message: String) : PhoneException(message)

/** Does things with the phone through ordinary Android calls. */
class Phone(private val context: Context, private val isAppVisible: () -> Boolean) {
    private val audio = context.getSystemService(AudioManager::class.java)

    /** Set when a call, music or directions were started here. They can take a moment to be heard. */
    @Volatile
    var startedSound = false

    /** Whether there is a call, or another app is playing music or a video. OpenVoice's own voice doesn't count. */
    fun isMakingSound(): Boolean = audio.mode != AudioManager.MODE_NORMAL ||
        audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA }

    fun isLocked(): Boolean = context.getSystemService(KeyguardManager::class.java).isDeviceLocked

    /** Android 10 and newer block apps from opening screens in the background, except in these cases. */
    fun canOpenScreens(): Boolean = Build.VERSION.SDK_INT < 29 || isAppVisible() ||
        ScreenControlService.instance != null || android.provider.Settings.canDrawOverlays(context)

    private fun open(intent: Intent, missing: String) {
        if (isLocked()) throw PhoneException("Please unlock your phone first.")
        if (!canOpenScreens()) {
            throw PhoneException("To do that from the background, turn on screen control for OpenVoice in its settings.")
        }
        try {
            (ScreenControlService.instance ?: context).startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            throw PhoneException(missing)
        } catch (_: SecurityException) {
            throw PhoneException("Your phone didn't allow that.")
        }
    }

    /** The installed app whose name is closest to [name]. */
    fun findApp(name: String): InstalledApp? {
        val packages = context.packageManager
        val launchable = packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        return Fuzzy.best(name, launchable) { it.loadLabel(packages).toString() }
            ?.let { InstalledApp(it.loadLabel(packages).toString(), ComponentName(it.activityInfo.packageName, it.activityInfo.name)) }
    }

    fun isBrowser(packageName: String): Boolean = context.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER), 0)
        .any { it.activityInfo.packageName == packageName }

    /** Brings an app back the way the user left it. False when it has no screen of its own to return to. */
    fun returnTo(packageName: String): Boolean {
        open(context.packageManager.getLaunchIntentForPackage(packageName) ?: return false, "I couldn't go back.")
        return true
    }

    /** Opens the installed app whose name is closest to [name] and returns its real name. */
    fun openApp(name: String): String {
        val app = findApp(name)
        if (app != null) {
            open(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app.component), "I couldn't open $name.")
            return app.name
        }
        // Phone makers rename these, so ask Android for whichever app does the job.
        val generic = when (Fuzzy.normalize(name)) {
            "camera" -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "browser", "internet", "web browser" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER)
            "email", "mail" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL)
            "messages", "messaging", "texts" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)
            "music" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
            "maps", "map" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MAPS)
            "gallery", "photos" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
            "calendar" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
            "calculator" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
            "contacts" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CONTACTS)
            "phone", "dialer" -> Intent(Intent.ACTION_DIAL)
            "clock" -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
            else -> throw AppNotFoundException("I couldn't find an app called $name.")
        }
        open(generic, "I couldn't find an app called $name.")
        return name
    }

    /** Names of the installed apps that can be opened. */
    fun appNames(): List<String> = context.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { it.loadLabel(context.packageManager).toString() }.distinct().sortedBy { it.lowercase() }

    fun setTimer(seconds: Int) = open(
        Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "OpenVoice")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
        "Your clock app doesn't accept timers from other apps.",
    )

    fun setAlarm(time: ClockTime) = open(
        Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, time.hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, time.minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "OpenVoice")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
        "Your clock app doesn't accept alarms from other apps.",
    )

    fun showAlarms() = open(Intent(AlarmClock.ACTION_SHOW_ALARMS), "I couldn't open your clock app.")

    fun changeVolume(change: VolumeChange) {
        val direction = when (change) {
            VolumeChange.UP -> AudioManager.ADJUST_RAISE
            VolumeChange.DOWN -> AudioManager.ADJUST_LOWER
            VolumeChange.MUTE -> AudioManager.ADJUST_MUTE
            VolumeChange.UNMUTE -> AudioManager.ADJUST_UNMUTE
        }
        // One step is hard to hear, so take two.
        repeat(if (change == VolumeChange.UP || change == VolumeChange.DOWN) 2 else 1) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
        }
    }

    fun setVolume(percent: Int) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * percent / 100f), AudioManager.FLAG_SHOW_UI)
    }

    fun setFlashlight(on: Boolean) {
        val cameras = context.getSystemService(CameraManager::class.java)
        try {
            val id = cameras.cameraIdList.firstOrNull {
                cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: throw PhoneException("This phone doesn't have a flashlight.")
            cameras.setTorchMode(id, on)
        } catch (_: android.hardware.camera2.CameraAccessException) {
            throw PhoneException("The camera is in use, so I can't switch the flashlight.")
        }
    }

    fun pressMediaKey(key: MediaKey) {
        val code = when (key) {
            MediaKey.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
            MediaKey.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            MediaKey.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            MediaKey.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }
        if (key != MediaKey.PAUSE) startedSound = true
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
    }

    fun playFromSearch(query: String) = open(
        Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            .putExtra(SearchManager.QUERY, query),
        "I couldn't find a music app that can play $query.",
    ).also { startedSound = true }

    fun has(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Finds a phone number for a spoken name, or accepts a spoken number as it is. */
    fun findContact(who: String): Contact {
        val digits = who.filter { it.isDigit() || it == '+' }
        if (digits.length >= 3 && who.none { it.isLetter() }) return Contact(who, digits)
        if (!has(Manifest.permission.READ_CONTACTS)) {
            throw PhoneException("I need permission to see your contacts. You can allow it in OpenVoice's settings.")
        }
        val name = who.replaceFirst(Regex("^my ", RegexOption.IGNORE_CASE), "")
        val contacts = mutableListOf<Contact>()
        val columns = arrayOf(PhoneNumbers.DISPLAY_NAME_PRIMARY, PhoneNumbers.NUMBER)
        // Default and mobile numbers first, so they win when one person has several.
        val order = "${PhoneNumbers.IS_SUPER_PRIMARY} DESC, ${PhoneNumbers.TYPE} = ${PhoneNumbers.TYPE_MOBILE} DESC"
        context.contentResolver.query(PhoneNumbers.CONTENT_URI, columns, null, null, order)?.use {
            while (it.moveToNext()) contacts += Contact(it.getString(0) ?: continue, it.getString(1) ?: continue)
        }
        val others = familyNames.firstOrNull { name.lowercase() in it }.orEmpty() + name
        return others.mapNotNull { option -> Fuzzy.best(option, contacts, 0.72) { it.name } }
            .maxByOrNull { contact -> others.maxOf { Fuzzy.score(it, contact.name) } }
            ?: throw PhoneException("I couldn't find $name in your contacts.")
    }

    fun call(contact: Contact) {
        val direct = has(Manifest.permission.CALL_PHONE)
        open(
            Intent(if (direct) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.fromParts("tel", contact.number, null)),
            "This device can't make calls.",
        )
        startedSound = true
    }

    /** True when the message was sent, false when a messaging app was opened with it filled in. */
    fun sendMessage(contact: Contact, body: String): Boolean {
        val canSend = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
        if (canSend && has(Manifest.permission.SEND_SMS)) {
            val sms = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java)
            else @Suppress("DEPRECATION") SmsManager.getDefault()
            try {
                sms.sendMultipartTextMessage(contact.number, null, sms.divideMessage(body), null, null)
            } catch (_: RuntimeException) {
                throw PhoneException("The message could not be sent.")
            }
            return true
        }
        open(
            Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", contact.number, null)).putExtra("sms_body", body),
            "I couldn't find a messaging app.",
        )
        return false
    }

    fun searchWeb(query: String) = open(
        Intent(Intent.ACTION_VIEW, "https://duckduckgo.com/".toUri().buildUpon().appendQueryParameter("q", query).build()),
        "I couldn't find a web browser.",
    )

    fun navigate(place: String) = open(
        Intent(Intent.ACTION_VIEW, "geo:0,0?q=${Uri.encode(place)}".toUri()),
        "I couldn't find a maps app.",
    ).also { startedSound = true }

    fun openSettings(page: SettingsPage) = open(
        Intent(
            when (page) {
                SettingsPage.MAIN -> android.provider.Settings.ACTION_SETTINGS
                SettingsPage.WIFI -> android.provider.Settings.ACTION_WIFI_SETTINGS
                SettingsPage.BLUETOOTH -> android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
                SettingsPage.SOUND -> android.provider.Settings.ACTION_SOUND_SETTINGS
                SettingsPage.DISPLAY -> android.provider.Settings.ACTION_DISPLAY_SETTINGS
                SettingsPage.BATTERY -> Intent.ACTION_POWER_USAGE_SUMMARY
                SettingsPage.APPS -> android.provider.Settings.ACTION_APPLICATION_SETTINGS
                SettingsPage.LOCATION -> android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS
                SettingsPage.ACCESSIBILITY -> android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS
            },
        ),
        "I couldn't open that settings page.",
    )

    /** Percent charged, and whether it is charging. */
    fun battery(): Pair<Int, Boolean> {
        val manager = context.getSystemService(BatteryManager::class.java)
        return manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) to manager.isCharging
    }

    private companion object {
        val familyNames = listOf(
            listOf("mom", "mum", "mommy", "mother", "mama"),
            listOf("dad", "daddy", "father", "papa"),
            listOf("grandma", "granny", "grandmother", "nana"),
            listOf("grandpa", "grandad", "grandfather"),
        )
    }
}
