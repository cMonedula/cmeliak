package sk.cmeliak.app.trip

import android.content.Context
import android.content.Intent

object ZsskLauncher {
    const val ZSSK_PACKAGE = "sk.zssk.mobapp.android"

    fun createLaunchIntent(context: Context): Intent =
        CarrierLauncher.createOpenIntent(context, Carrier.ZSSK)

    fun openZsskApp(context: Context) {
        CarrierLauncher.openCarrier(context, Carrier.ZSSK)
    }
}
