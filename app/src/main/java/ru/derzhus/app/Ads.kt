package ru.derzhus.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.yandex.mobile.ads.banner.BannerAdSize
import com.yandex.mobile.ads.banner.BannerAdView
import com.yandex.mobile.ads.common.AdError
import com.yandex.mobile.ads.common.AdRequest
import com.yandex.mobile.ads.common.AdRequestError
import com.yandex.mobile.ads.common.ImpressionData
import com.yandex.mobile.ads.interstitial.InterstitialAd
import com.yandex.mobile.ads.interstitial.InterstitialAdEventListener
import com.yandex.mobile.ads.interstitial.InterstitialAdLoadListener
import com.yandex.mobile.ads.interstitial.InterstitialAdLoader

/*
 * Реклама Яндекса. Весь код рекламы собран в этом файле.
 * Приложение работает офлайн: без интернета реклама не загружается и не занимает места.
 * Рекламы нет на экранах помощи, наград, целей и привычек. Баннер только на вкладках «Достижения» и «Профиль».
 */

object AdIds {
    const val BANNER_AWARDS = "R-M-20561573-2"
    const val BANNER_PROFILE = "R-M-20561573-3"
    const val INTERSTITIAL = "R-M-20561573-1"
}

object Net {
    fun isOnline(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (e: Exception) {
        false
    }
}

tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Когда можно показывать межстраничную рекламу: с 3-го дня использования, не чаще чем через 7 переходов между вкладками. */
object AdGate {
    const val MIN_DAYS = 3L
    const val MIN_TRANSITIONS = 7
    private const val DAY_MS = 24L * 60 * 60 * 1000

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ads_gate", Context.MODE_PRIVATE)

    fun daysSinceInstall(ctx: Context): Long {
        val first = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).firstInstallTime
        } catch (e: Exception) {
            System.currentTimeMillis()
        }
        return (System.currentTimeMillis() - first) / DAY_MS
    }

    /** Считает переход между вкладками. Истина, если пора показать рекламу (переход «Увлечения → Достижения»). */
    fun onTransition(ctx: Context, from: MainTab, to: MainTab): Boolean {
        val p = prefs(ctx)
        val count = p.getInt("transitions", 0) + 1
        p.edit().putInt("transitions", count).apply()
        return from == MainTab.Hobbies && to == MainTab.Awards &&
            count >= MIN_TRANSITIONS && daysSinceInstall(ctx) >= MIN_DAYS
    }

    fun markShown(ctx: Context) {
        prefs(ctx).edit().putInt("transitions", 0).apply()
    }
}

/** Загружает межстраничную рекламу заранее и показывает её по команде. */
class InterstitialController(private val activity: Activity) {
    private var loader: InterstitialAdLoader? = null
    private var loaded: InterstitialAd? = null
    private var loading = false
    private var lastAttempt = 0L

    fun preload() {
        if (loaded != null || loading || !Net.isOnline(activity)) return
        val now = SystemClock.elapsedRealtime()
        if (lastAttempt != 0L && now - lastAttempt < RETRY_MS) return
        lastAttempt = now
        loading = true
        try {
            val l = loader ?: InterstitialAdLoader(activity).also { loader = it }
            l.loadAd(
                AdRequest.Builder(AdIds.INTERSTITIAL).build(),
                object : InterstitialAdLoadListener {
                    override fun onAdLoaded(ad: InterstitialAd) {
                        loaded = ad
                        loading = false
                    }

                    override fun onAdFailedToLoad(adRequestError: AdRequestError) {
                        loading = false
                    }
                }
            )
        } catch (e: Throwable) {
            loading = false
        }
    }

    /** Показывает рекламу, если она уже загружена. Возвращает истину, если показ начат. */
    fun show(): Boolean {
        val ad = loaded ?: return false
        loaded = null
        return try {
            ad.setAdEventListener(object : InterstitialAdEventListener {
                override fun onAdShown() {}
                override fun onAdFailedToShow(adError: AdError) {
                    ad.setAdEventListener(null)
                }

                override fun onAdDismissed() {
                    ad.setAdEventListener(null)
                }

                override fun onAdClicked() {}
                override fun onAdImpression(impressionData: ImpressionData?) {}
            })
            ad.show(activity)
            true
        } catch (e: Throwable) {
            false
        }
    }

    fun destroy() {
        loaded?.setAdEventListener(null)
        loaded = null
        loader = null
    }

    private companion object {
        const val RETRY_MS = 60_000L
    }
}

/** Закреплённый баннер внизу экрана. Без интернета не рисуется; пока реклама не загружена, места не занимает. */
@Composable
fun AdBanner(unitId: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val online = remember { Net.isOnline(ctx) }
    if (!online) return
    val widthDp = LocalConfiguration.current.screenWidthDp
    // key: при смене вкладки баннер создаётся заново со своим блоком
    key(unitId) {
        Box(modifier.fillMaxWidth().background(Bg)) {
            AndroidView(
                factory = { c ->
                    BannerAdView(c).apply {
                        setAdSize(BannerAdSize.sticky(c, widthDp))
                        loadAd(AdRequest.Builder(unitId).build())
                    }
                },
                onRelease = { it.destroy() },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
