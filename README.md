# gpanalytic SDK (Android)

## Ad load attempts (fill rate)

Report every ad load attempt, successful or not, from the load callbacks. Attempts are kept in their own local
queue and sent in batches, so attempts made offline are sent once the network is back, and custom events are not
delayed by them. Do not send impression revenue: AppLovin sends it server to server.

### AppLovin MAX

The SDK does not bring MAX into the app: the MAX calls work only in an app that has MAX itself.

```kotlin
// MaxAdListener (interstitial, rewarded, app open) and MaxAdViewAdListener (banner, MREC)
override fun onAdLoaded(ad: MaxAd) {
    GPAnalytic.onMaxAdLoaded(ad)                                  // optional: adUnitName = "inter_main"
    // ...
}

override fun onAdLoadFailed(adUnitId: String, error: MaxError) {
    GPAnalytic.onMaxAdLoadFailed(adUnitId, error, MaxAdFormat.INTERSTITIAL)
    // ...
}
```

- Put the calls into every listener, including retries after a failed load.
- Banners and MRECs with auto refresh call `onAdLoaded` / `onAdLoadFailed` on every refresh: keep the calls there,
  every refresh is an attempt.
- `format` of `onMaxAdLoadFailed` is optional: without it the format of the unit's last successful load is used, which
  is unknown before the first one. Pass it when you can.

### Other mediation

```kotlin
GPAnalytic.sendAdRequest(
    mediation = "admob",
    loaded = false,
    format = "inter",          // appopen, inter, banner, mrec, rewarded, native
    adUnitId = unitId,
    errorCode = error.code,
    errorMessage = error.message,
)
```
