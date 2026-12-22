package io.github.namanwtf.engram.ui.privacy

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.state.CallsPlacesModel
import io.github.namanwtf.engram.ui.state.PauseChoice
import io.github.namanwtf.engram.ui.state.PrivacyModel
import io.github.namanwtf.engram.core.store.PlaceLabel

/**
 * What the Settings pages built on [io.github.namanwtf.engram.ui.state.PrivacyState] can ask for: the switches of Sources, the lock, the
 * other apps, and forgetting. The pages are drawn from a state and these actions, so the same page can be drawn in a test; the app
 * passes [PrivacyModel.actions]. Every action does nothing by default.
 */
interface PrivacyActions {
    fun setConsent(source: CaptureSource, enabled: Boolean) {}
    fun setNotificationApp(pkg: String, enabled: Boolean) {}
    fun openAppPicker() {}
    fun setCalendar(id: String, enabled: Boolean) {}
    fun readCalendarNow() {}
    fun fixAccess(source: CaptureSource) {}
    fun setLinkClass(pkg: String, dataClass: String, enabled: Boolean) {}
    /** Every kind of access [pkg] has, turned off at once (D422). */
    fun cutOff(pkg: String) {}
    fun confirm(id: String) {}
    fun reject(id: String) {}
    fun forgetSource(source: CaptureSource) {}
    fun forgetEverything() {}
    /** Everything kept from [from] (included) until [until] (not included), as just counted (D423). */
    fun forgetKeptBetween(from: Long, until: Long) {}
    fun compactNow() {}
    fun deleteVault() {}
    fun retry() {}
    fun setLockDelay(ms: Long) {}
    fun setLockOnScreenOff(on: Boolean) {}
    fun setAskToUnlock(on: Boolean) {}
    fun setHideInScreenshots(on: Boolean) {}
    fun lockNow() {}
}

/** The [PrivacyActions] of the app: each goes to the model. */
fun PrivacyModel.actions(): PrivacyActions = object : PrivacyActions {
    val m = this@actions
    override fun setConsent(source: CaptureSource, enabled: Boolean) = m.setConsent(source, enabled)
    override fun setNotificationApp(pkg: String, enabled: Boolean) = m.setNotificationApp(pkg, enabled)
    override fun openAppPicker() = m.openAppPicker()
    override fun setCalendar(id: String, enabled: Boolean) = m.setCalendar(id, enabled)
    override fun readCalendarNow() { m.readCalendarNow() }
    override fun fixAccess(source: CaptureSource) { m.fixAccess(source) }
    override fun setLinkClass(pkg: String, dataClass: String, enabled: Boolean) = m.setLinkClass(pkg, dataClass, enabled)
    override fun cutOff(pkg: String) = m.cutOff(pkg)
    override fun confirm(id: String) = m.confirm(id)
    override fun reject(id: String) = m.reject(id)
    override fun forgetSource(source: CaptureSource) = m.forgetSource(source)
    override fun forgetEverything() = m.forgetEverything()
    override fun forgetKeptBetween(from: Long, until: Long) = m.forgetKeptBetween(from, until)
    override fun compactNow() = m.compactNow()
    override fun deleteVault() = m.deleteVault()
    override fun retry() = m.retry()
    override fun setLockDelay(ms: Long) = m.setLockDelay(ms)
    override fun setLockOnScreenOff(on: Boolean) = m.setLockOnScreenOff(on)
    override fun setAskToUnlock(on: Boolean) = m.setAskToUnlock(on)
    override fun setHideInScreenshots(on: Boolean) = m.setHideInScreenshots(on)
    override fun lockNow() = m.lockNow()
}

/** What the Calls and places page can ask for (D144, D146); nothing by default. The app passes [CallsPlacesModel.actions]. */
interface CallsPlacesActions {
    fun pause(source: CaptureSource, choice: PauseChoice) {}
    fun resume(source: CaptureSource) {}
    fun deleteBetween(source: CaptureSource, from: Long, to: Long) {}
    fun readCallsNow() {}
    fun setGps(on: Boolean) {}
    fun renamePlace(placeId: String, name: String, label: PlaceLabel) {}
    fun deletePlace(placeId: String) {}
}

/** The [CallsPlacesActions] of the app: each goes to the model. */
fun CallsPlacesModel.actions(): CallsPlacesActions = object : CallsPlacesActions {
    val m = this@actions
    override fun pause(source: CaptureSource, choice: PauseChoice) = m.pause(source, choice)
    override fun resume(source: CaptureSource) = m.resume(source)
    override fun deleteBetween(source: CaptureSource, from: Long, to: Long) { m.deleteBetween(source, from, to) }
    override fun readCallsNow() { m.readCallsNow() }
    override fun setGps(on: Boolean) = m.setGps(on)
    override fun renamePlace(placeId: String, name: String, label: PlaceLabel) = m.renamePlace(placeId, name, label)
    override fun deletePlace(placeId: String) = m.deletePlace(placeId)
}
