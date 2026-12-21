package sk.cmeliak.app

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import sk.cmeliak.app.security.SecurityValidators
import sk.cmeliak.app.system.AppIconManager
import sk.cmeliak.app.tickets.HistoricTrainJsonParser

/**
 * Extracts all shared/opened ticket URIs from VIEW, SEND, SEND_MULTIPLE, or forwarded
 * share intents while preserving order and deduplicating.
 * When [appPackageName] is provided, restricts URIs to safe external `content://` providers.
 */
fun extractIncomingTicketUris(intent: Intent?, appPackageName: String? = null): List<Uri> {
    if (intent == null) return emptyList()
    val incomingUris = LinkedHashSet<Uri>()
    when (intent.action) {
        TicketShareActivity.ACTION_IMPORT_SHARED_TICKETS -> {
            val forwarded: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(TicketShareActivity.EXTRA_SHARED_URIS, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra(TicketShareActivity.EXTRA_SHARED_URIS)
            }
            forwarded?.forEach { incomingUris.add(it) }
            intent.data?.let { incomingUris.add(it) }
        }
        Intent.ACTION_VIEW -> {
            intent.data?.let { incomingUris.add(it) }
        }
        Intent.ACTION_SEND -> {
            val extraStream: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            extraStream?.let { incomingUris.add(it) }
        }
        Intent.ACTION_SEND_MULTIPLE -> {
            val streams: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            streams?.forEach { incomingUris.add(it) }
        }
    }
    // Fallback for file managers & galleries passing URIs only via ClipData
    val isSupportedAction = intent.action == Intent.ACTION_SEND ||
        intent.action == Intent.ACTION_SEND_MULTIPLE ||
        intent.action == Intent.ACTION_VIEW ||
        intent.action == TicketShareActivity.ACTION_IMPORT_SHARED_TICKETS
    if (incomingUris.isEmpty() && isSupportedAction) {
        val clip = intent.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { incomingUris.add(it) }
            }
        }
    }
    return if (appPackageName != null) {
        incomingUris.filter { uri ->
            SecurityValidators.isSafeExternalImportUri(uri.scheme, uri.authority, appPackageName)
        }
    } else {
        incomingUris.toList()
    }
}

private const val MAX_SHARED_JSON_TEXT_LENGTH = 2_000_000

/**
 * Extracts raw historic-train JSON text shared via `EXTRA_TEXT` (or forwarded via
 * [TicketShareActivity.EXTRA_SHARED_JSON_TEXT]). Returns `null` for normal notes or URLs.
 */
fun extractIncomingHistoricJsonText(intent: Intent?): String? {
    if (intent == null) return null
    val raw: String? = when (intent.action) {
        TicketShareActivity.ACTION_IMPORT_SHARED_TICKETS ->
            intent.getStringExtra(TicketShareActivity.EXTRA_SHARED_JSON_TEXT)
        Intent.ACTION_SEND ->
            intent.getStringExtra(Intent.EXTRA_TEXT)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        else -> null
    }
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isBlank() || trimmed.length > MAX_SHARED_JSON_TEXT_LENGTH) return null
    return if (HistoricTrainJsonParser.isHistoricTrainJsonBytes(trimmed.toByteArray(Charsets.UTF_8))) {
        trimmed
    } else {
        null
    }
}

/**
 * Translucent trampoline that catches external SEND / VIEW share intents in a neutral task,
 * forwards temporary URI read permissions into the existing singleTask MainActivity (via its
 * active launcher alias so Android matches the existing launcher task), and exits immediately.
 */
class TicketShareActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uris = extractIncomingTicketUris(intent, packageName)
        val forwardIntent = AppIconManager.createMainLaunchIntent(this)
        if (uris.isNotEmpty()) {
            forwardIntent.action = ACTION_IMPORT_SHARED_TICKETS
            forwardIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            forwardIntent.putParcelableArrayListExtra(EXTRA_SHARED_URIS, ArrayList(uris))
            if (uris.size == 1) {
                forwardIntent.data = uris.first()
            }
            val clipData = ClipData.newRawUri("cmeliak_tickets", uris.first())
            for (i in 1 until uris.size) {
                clipData.addItem(ClipData.Item(uris[i]))
            }
            forwardIntent.clipData = clipData
        } else {
            val sharedJson = extractIncomingHistoricJsonText(intent)
            if (sharedJson != null) {
                forwardIntent.action = ACTION_IMPORT_SHARED_TICKETS
                forwardIntent.putExtra(EXTRA_SHARED_JSON_TEXT, sharedJson)
            }
        }

        val started = runCatching {
            startActivity(forwardIntent)
        }.isSuccess
        if (!started) {
            runCatching {
                startActivity(Intent(forwardIntent).setClass(this, MainActivity::class.java))
            }
        }

        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        const val ACTION_IMPORT_SHARED_TICKETS = "sk.cmeliak.app.ACTION_IMPORT_SHARED_TICKETS"
        const val EXTRA_SHARED_URIS = "sk.cmeliak.app.EXTRA_SHARED_URIS"
        const val EXTRA_SHARED_JSON_TEXT = "sk.cmeliak.app.EXTRA_SHARED_JSON_TEXT"
    }
}
