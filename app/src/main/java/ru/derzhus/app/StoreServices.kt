package ru.derzhus.app

import android.app.Activity
import android.content.Context
import ru.rustore.sdk.appupdate.manager.factory.RuStoreAppUpdateManagerFactory
import ru.rustore.sdk.appupdate.model.AppUpdateOptions
import ru.rustore.sdk.appupdate.model.AppUpdateType
import ru.rustore.sdk.appupdate.model.InstallStatus
import ru.rustore.sdk.appupdate.model.UpdateAvailability
import ru.rustore.sdk.review.RuStoreReviewManagerFactory

/*
 * RuStore Update и RuStore Review. Работают, только если приложение установлено из RuStore
 * и RuStore есть на телефоне; иначе вызовы тихо завершаются ошибкой, которую мы игнорируем.
 */
class StoreServices(activity: Activity) {
    private val app = activity.applicationContext
    private val ui = activity
    private val prefs = app.getSharedPreferences("store_services", Context.MODE_PRIVATE)

    private val updateManager by lazy { RuStoreAppUpdateManagerFactory.create(app) }
    private val reviewManager by lazy { RuStoreReviewManagerFactory.create(app) }

    /** Проверяет обновление не чаще раза в сутки. Когда файл скачан, вызывает onReady. */
    fun checkForUpdate(onReady: () -> Unit) {
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("update_check", 0L) < DAY_MS) return
        if (!Net.isOnline(app)) return
        prefs.edit().putLong("update_check", now).apply()
        try {
            updateManager.registerListener { state ->
                if (state.installStatus == InstallStatus.DOWNLOADED) ui.runOnUiThread { onReady() }
            }
            updateManager.getAppUpdateInfo()
                .addOnSuccessListener { info ->
                    if (info.updateAvailability == UpdateAvailability.UPDATE_AVAILABLE) {
                        updateManager.startUpdateFlow(info, AppUpdateOptions.Builder().build())
                            .addOnSuccessListener { }
                            .addOnFailureListener { }
                    }
                }
                .addOnFailureListener { }
        } catch (e: Throwable) {
            // RuStore недоступен: приложение работает как обычно
        }
    }

    /** Устанавливает уже скачанное обновление (приложение перезапустится). */
    fun completeUpdate() {
        try {
            updateManager
                .completeUpdate(AppUpdateOptions.Builder().appUpdateType(AppUpdateType.FLEXIBLE).build())
                .addOnFailureListener { }
        } catch (e: Throwable) {
        }
    }

    /** Окно оценки RuStore: один раз, не раньше 7-го дня использования. */
    fun maybeAskReview() {
        if (prefs.getBoolean("review_asked", false)) return
        if (AdGate.daysSinceInstall(app) < REVIEW_MIN_DAYS) return
        if (!Net.isOnline(app)) return
        try {
            reviewManager.requestReviewFlow()
                .addOnSuccessListener { info ->
                    prefs.edit().putBoolean("review_asked", true).apply()
                    reviewManager.launchReviewFlow(info)
                        .addOnSuccessListener { }
                        .addOnFailureListener { }
                }
                .addOnFailureListener { }
        } catch (e: Throwable) {
        }
    }

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val REVIEW_MIN_DAYS = 7L
    }
}
