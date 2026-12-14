package com.analytic.atribution.gb

import android.os.Bundle
import android.view.View
import com.analytic.atribution.gb.clarity.ClarityInfo
import com.applovin.mediation.MaxAd
import com.applovin.mediation.MaxAdFormat
import com.applovin.mediation.MaxError
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Caller friendly API of the analytic library. All methods can be called from any context,
 * not blocking and never throws.
 *
 * Initialization is automatic, but you must call [setHost]
 * with the ip address or domain name of the server for it to be possible.
 *
 * Other methods are optional.
 */
object GPAnalytic {
    /**
     * Sets the hostname of the analytic server. Note that you have
     * 5 seconds to call this function, otherwise initialization process will be aborted.
     *
     * @param host Hostname of the server. For example: `analytic.com`, `127.0.0.1`.
     * @param secure Whether to use secure protocols (https instead of http etc.)
     * @param facebookAppId Facebook App ID, used to read the Meta Install Referrer. Optional:
     * `com.facebook.sdk.ApplicationId` from the manifest is used when present (and wins over this
     * value, with a warning in the log if they differ).
     */
    @JvmOverloads
    fun setHost(host: String, secure: Boolean = false, facebookAppId: String? = null) {
        scope.launch {
            Locator.resolve<StatisticService>().setHost(host, secure, facebookAppId)
        }
    }

    /**
     * Saves additional data locally and triggers http request if called with new data, so
     * it's better to provide all additional data in one call if possible.
     *
     * Nulls treated as "no value" and will not delete previously set values.
     */
    fun setAdditionalUserData(
        affiseClickId: String? = null,
        affisePromoCode: String? = null,
        webCustomerId: String? = null,
    ) {
        scope.launch {
            Locator.resolve<StatisticService>().setAdditionalUserData(
                affiseClickId = affiseClickId,
                affisePromoCode = affisePromoCode,
                webCustomerId = webCustomerId,
            )
        }
    }

    /**
     * Adds custom event to the queue. They'll be sent to the server once there's more than 10
     * events in the queue or more than 10 seconds passed from oldest event in the queue. Currently
     * there's no way to trigger flush externally.
     *
     * Note that all not custom events are managed by SDK
     * automatically, only use this for custom events like `screen_open`, `button_pressed` etc.
     *
     * @param name Name of the event.
     * @param parameters Parameters of the event. Provided bundle must contain only json
     * compatible primitives types (e.g. one of [Int], [Float], [String], [Boolean], null).
     * Defaults to empty bundle
     * @param timestamp Timestamp of when event occur. Defaults to [System.currentTimeMillis]
     */
    fun sendEvent(
        name: String,
        parameters: Bundle? = null,
        timestamp: Long? = null
    ) {
        val jsonObject = JSONObject()
        parameters?.keySet()?.forEach { key ->
            val value = parameters.get(key)
            jsonObject.put(key, value)
        }

        val event = Event(
            UUID.randomUUID().toString(),
            timestamp ?: System.currentTimeMillis(),
            name,
            jsonObject
        )

        scope.launch {
            val service = Locator.resolve<StatisticService>()
            service.enqueueEvent(event)
        }
    }

    /**
     * Reports an ad load attempt, successful or not, for fill rate by user, format and network.
     * Call it in every load callback, including retries and banner auto refresh. Attempts are
     * sent in batches through their own local queue, so the ones made offline are sent later.
     *
     * With AppLovin MAX use [onMaxAdLoaded] and [onMaxAdLoadFailed] instead: they fill the fields
     * from MAX objects.
     *
     * @param mediation Mediation, e.g. `max`.
     * @param loaded Whether the ad loaded.
     * @param format One of `appopen`, `inter`, `banner`, `mrec`, `rewarded`, `native`.
     * @param adUnitId Ad unit id.
     * @param adUnitName Name of the ad unit, if the app knows it.
     * @param errorCode Error code of a failed load.
     * @param errorMessage Error message of a failed load.
     * @param winnerNetwork Network that filled a successful load.
     * @param latencyMs Load time in milliseconds.
     * @param timestamp When the load finished. Defaults to [System.currentTimeMillis]
     */
    @JvmOverloads
    fun sendAdRequest(
        mediation: String,
        loaded: Boolean,
        format: String? = null,
        adUnitId: String? = null,
        adUnitName: String? = null,
        errorCode: Int? = null,
        errorMessage: String? = null,
        winnerNetwork: String? = null,
        latencyMs: Long? = null,
        timestamp: Long? = null,
    ) {
        val parameters = JSONObject()
            .put("mediation", mediation)
            .put("result", if (loaded) "loaded" else "failed")
            .put("format", format)
            .put("ad_unit_id", adUnitId)
            .put("ad_unit_name", adUnitName)
            .put("error_code", errorCode)
            .put("error_message", errorMessage)
            .put("winner_network", winnerNetwork)
            .put("latency_ms", latencyMs)
        val attempt = Event(
            UUID.randomUUID().toString(),
            timestamp ?: System.currentTimeMillis(),
            "ad_request",
            parameters
        )
        scope.launch {
            Locator.resolve<StatisticService>().enqueueAdRequest(attempt)
        }
    }

    /** Format of each MAX ad unit, from the loads seen so far: a failed load has no MaxAd. */
    private val maxUnitFormats = ConcurrentHashMap<String, String>()

    /**
     * Ad load attempt of AppLovin MAX, see [sendAdRequest]. Call from `onAdLoaded` of every
     * `MaxAdListener` and `MaxAdViewAdListener` (banners and MRECs call it on every auto refresh).
     *
     * The MAX SDK is a compileOnly dependency: an app without MAX never calls this, and nothing
     * of MAX is loaded.
     *
     * @param ad The loaded ad.
     * @param adUnitName Name of the ad unit, if the app knows it.
     */
    @JvmOverloads
    fun onMaxAdLoaded(ad: MaxAd, adUnitName: String? = null) {
        val format: String? = maxFormatName(ad.format)
        if (format != null) maxUnitFormats[ad.adUnitId] = format
        sendAdRequest(
            mediation = "max",
            loaded = true,
            format = format,
            adUnitId = ad.adUnitId,
            adUnitName = adUnitName,
            winnerNetwork = ad.networkName,
            latencyMs = ad.requestLatencyMillis,
        )
    }

    /**
     * Failed ad load of AppLovin MAX, see [onMaxAdLoaded]. Call from `onAdLoadFailed`.
     *
     * @param adUnitId Ad unit id from the callback.
     * @param error Error from the callback.
     * @param format Format of the ad unit. Optional: without it the format of the unit's last
     * successful load in this process is used, if there was one.
     * @param adUnitName Name of the ad unit, if the app knows it.
     */
    @JvmOverloads
    fun onMaxAdLoadFailed(
        adUnitId: String,
        error: MaxError,
        format: MaxAdFormat? = null,
        adUnitName: String? = null,
    ) {
        val formatName: String? = format?.let { maxFormatName(it) } ?: maxUnitFormats[adUnitId]
        if (format != null && formatName != null) maxUnitFormats[adUnitId] = formatName
        sendAdRequest(
            mediation = "max",
            loaded = false,
            format = formatName,
            adUnitId = adUnitId,
            adUnitName = adUnitName,
            errorCode = error.code,
            errorMessage = error.message,
            latencyMs = error.requestLatencyMillis,
        )
    }

    /** Format names of the table `general_ad_requests_raw`. */
    private fun maxFormatName(format: MaxAdFormat?): String? = when (format) {
        MaxAdFormat.APP_OPEN -> "appopen"
        MaxAdFormat.INTERSTITIAL -> "inter"
        // Leader is the tablet banner
        MaxAdFormat.BANNER, MaxAdFormat.LEADER -> "banner"
        MaxAdFormat.MREC -> "mrec"
        MaxAdFormat.REWARDED -> "rewarded"
        MaxAdFormat.NATIVE -> "native"
        else -> format?.label?.lowercase()
    }

    /**
     * Returns the Microsoft Clarity configuration delivered by the analytics admin console.
     * Suspends until the configuration has been fetched. If the fetch fails, returns
     * [ClarityInfo.EMPTY] (projectId null) and Clarity is not initialized.
     */
    suspend fun getClarityInfo(): ClarityInfo {
        return Locator.resolve<StatisticService>().awaitClarityInfo()
    }

    /**
     * Forwards GDPR consent state to the Clarity SDK so session recording respects the
     * user's choice. May be called before Clarity has initialized — the value is buffered
     * and applied as soon as init completes. No-op if `projectId` was empty (Clarity
     * disabled).
     */
    fun setClarityConsent(hasConsent: Boolean) {
        scope.launch {
            Locator.resolve<StatisticService>().setClarityConsent(hasConsent)
        }
    }

    /**
     * Masks an XML/Android View from Clarity session recordings. No-op when Clarity is
     * not initialized.
     */
    fun maskClarityView(view: View) {
        scope.launch {
            Locator.resolve<StatisticService>().maskClarityView(view)
        }
    }

    /**
     * Removes a previously applied [maskClarityView] directive. No-op when Clarity is
     * not initialized.
     */
    fun unmaskClarityView(view: View) {
        scope.launch {
            Locator.resolve<StatisticService>().unmaskClarityView(view)
        }
    }

    /**
     * Signals that the user has just landed on a paywall screen. The first call ever locks
     * in `time_to_paywall_ms` (millis since install), `actions_before_paywall`,
     * `inters_shown_before_paywall`, `aoa_shown_before_paywall`. Subsequent calls are
     * no-ops. Locked values persist across process death and ship on the next user-data
     * POST (triggered automatically by this call).
     */
    fun notifyPaywallOpened() {
        scope.launch {
            Locator.resolve<StatisticService>().notifyPaywallOpened()
        }
    }

    /**
     * Signals that the user pressed the "Buy" button. The first call after the first
     * [notifyPaywallOpened] locks in `paywall_conversion_time_us`. No-op if called before
     * a paywall_opened signal or if already locked.
     */
    fun notifyPurchaseStarted() {
        scope.launch {
            Locator.resolve<StatisticService>().notifyPurchaseStarted()
        }
    }

    /**
     * Signals that the billing flow has finished (subscription granted / purchase
     * completed). The first call after the first [notifyPurchaseStarted] locks in
     * `click_to_pay_time_s`. No-op if called before a purchase_started signal or if
     * already locked.
     */
    fun notifyPurchaseCompleted() {
        scope.launch {
            Locator.resolve<StatisticService>().notifyPurchaseCompleted()
        }
    }

    /**
     * Increments the count of interstitial ads shown. Frozen into
     * `inters_shown_before_paywall` on the first [notifyPaywallOpened].
     */
    fun notifyInterstitialShown() {
        scope.launch {
            Locator.resolve<StatisticService>().notifyInterstitialShown()
        }
    }

    /**
     * Increments the count of App Open Ads shown. Frozen into
     * `aoa_shown_before_paywall` on the first [notifyPaywallOpened].
     */
    fun notifyAoaShown() {
        scope.launch {
            Locator.resolve<StatisticService>().notifyAoaShown()
        }
    }

    /**
     * Increments the count of arbitrary user actions (taps / clicks / interactions) before
     * the first paywall. Frozen into `actions_before_paywall` on the first
     * [notifyPaywallOpened]. Typical wiring: call from a base Activity / Fragment in the
     * "user did something" hook.
     */
    fun notifyUserAction() {
        scope.launch {
            Locator.resolve<StatisticService>().notifyUserAction()
        }
    }

    /**
     * Stores the user's GDPR consent status as a user property (`gdpr_consent_status`).
     * Accepts only `"accepted"`, `"rejected"`, `"unknown"`. Other values are ignored with
     * a warning log. Defaults to `"unknown"` until set.
     *
     * Independent of [setClarityConsent], which forwards consent to the Clarity SDK.
     */
    fun setGdprConsent(status: String) {
        scope.launch {
            Locator.resolve<StatisticService>().setGdprConsent(status)
        }
    }
}
