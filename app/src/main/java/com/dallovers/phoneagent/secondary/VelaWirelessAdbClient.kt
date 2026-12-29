package com.dallovers.phoneagent.secondary

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import com.dallovers.phoneagent.AgentApplication
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.LocalServices
import io.github.muntashirakon.adb.android.AdbMdns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.conscrypt.Conscrypt
import java.io.File
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit
import javax.security.auth.x500.X500Principal

/**
 * Built-in Android 11+ Wireless Debugging ADB client (TLS 1.3 + SPAKE2 + mDNS).
 * Eliminates the need for any third-party Shizuku app: the user pairs once via Android's native
 * Wireless Debugging screen (even directly from the notification shade via RemoteInput), and Vela
 * bootstraps its own loopback [VelaShellDaemonMain] under `uid=2000`.
 */
class VelaWirelessAdbClient(context: Context) {
    private val appContext = context.applicationContext
    private val identityDir = File(appContext.filesDir, "vela_adb_identity")
    private val keyFile = File(identityDir, "private.pk8")
    private val certFile = File(identityDir, "cert.der")

    private var pairingMdns: AdbMdns? = null
    private var pairingMulticastLock: WifiManager.MulticastLock? = null
    @Volatile
    private var manager: VelaAdbConnectionManager? = null

    fun isWifiConnected(): Boolean {
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun acquireMulticastLock(tag: String): WifiManager.MulticastLock? = runCatching {
        val wm = appContext.getSystemService(WifiManager::class.java) ?: return null
        wm.createMulticastLock(tag).apply {
            setReferenceCounted(false)
            acquire()
        }
    }.getOrNull()

    private fun ensureManager(): VelaAdbConnectionManager {
        manager?.let { return it }
        synchronized(this) {
            manager?.let { return it }
            ensureConscryptInstalled()
            val (privateKey, cert) = loadOrGenerateIdentity()
            return VelaAdbConnectionManager(privateKey, cert).also { manager = it }
        }
    }

    fun startPairingDiscovery(onDiscovered: (host: String, port: Int) -> Unit) {
        stopPairingDiscovery()
        pairingMulticastLock = acquireMulticastLock("vela:adb_pairing_mdns")
        val mdns = AdbMdns(appContext, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { hostAddress, port ->
            if (port in 1..65535) {
                val host = hostAddress?.hostAddress?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
                onDiscovered(host, port)
                postPairingInputNotification(host, port)
            }
        }
        pairingMdns = mdns
        runCatching { mdns.start() }
        postWaitingPairingNotification()
    }

    fun stopPairingDiscovery() {
        runCatching { pairingMdns?.stop() }
        pairingMdns = null
        runCatching {
            if (pairingMulticastLock?.isHeld == true) pairingMulticastLock?.release()
        }
        pairingMulticastLock = null
        cancelPairingNotification()
    }

    suspend fun pair(host: String, port: Int, pairingCode: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isWifiConnected()) {
            return@withContext Result.failure(IllegalStateException("当前未连接 Wi‑Fi：请先连接 Wi‑Fi 并打开系统「无线调试」后再配对。"))
        }
        val cleanCode = pairingCode.filter { it.isDigit() }
        if (cleanCode.length != 6) {
            return@withContext Result.failure(IllegalArgumentException("请输入 6 位无线调试配对码"))
        }
        if (port !in 1..65535) {
            return@withContext Result.failure(IllegalArgumentException("配对端口无效：$port"))
        }
        val safeHost = host.trim().ifBlank { "127.0.0.1" }
        runCatching {
            val adb = ensureManager()
            val paired = adb.pair(safeHost, port, cleanCode)
            check(paired) { "无线调试配对未通过，请核对配对码和端口是否已刷新" }
        }
    }

    /**
     * Connects to the device's local Wireless Debugging daemon (`adbd`) and launches Vela's
     * persistent background [VelaShellDaemonMain] under `uid=2000`.
     */
    suspend fun connectAndLaunchDaemon(
        token: String,
        daemonPort: Int,
        explicitHost: String? = null,
        explicitPort: Int? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isWifiConnected()) {
            return@withContext Result.failure(
                IllegalStateException("当前未连接 Wi‑Fi：Android 系统的「无线调试」必须先连上 Wi‑Fi 才能开启；成功启动内置通道后，即使断开 Wi‑Fi 副屏仍可继续使用。")
            )
        }
        val multicastLock = acquireMulticastLock("vela:adb_connect_mdns")
        try {
            runCatching {
                val adb = ensureManager()
                val connected = if (explicitPort != null && explicitPort in 1..65535) {
                    val host = explicitHost?.trim().orEmpty().ifBlank { "127.0.0.1" }
                    adb.connect(host, explicitPort)
                } else {
                    adb.autoConnect(appContext, 6500L)
                }
                check(connected) { "未能连上本机无线调试服务：请确认系统「开发者选项 → 无线调试」已开启；若是首次使用或更换了网络，请先点「重新配对」输入一次 6 位配对码。" }

                val apkPath = appContext.applicationInfo.sourceDir
                val launchCmd = buildDaemonBootstrapCommand(apkPath, token, daemonPort)
                adb.openStream(LocalServices.SHELL).use { stream ->
                    val payload = "$launchCmd\n".toByteArray(StandardCharsets.UTF_8)
                    stream.write(payload, 0, payload.size)
                    stream.flush()
                    // Give adbd a short moment to fork the setsid/nohup daemon before closing the shell stream.
                    Thread.sleep(450)
                }
                runCatching { adb.disconnect() }
                Unit
            }
        } finally {
            runCatching {
                if (multicastLock?.isHeld == true) multicastLock.release()
            }
        }
    }

    fun postPairingStatusNotification(title: String, body: String) {
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
        ensureNotificationChannel(nm)
        // Clear the old ongoing waiting/input notification first so the success alert stands out clearly.
        runCatching { nm.cancel(NOTIFICATION_ID) }
        val openControl = buildOpenControlPendingIntent(RESULT_NOTIFICATION_ID)
        val notification = Notification.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(com.dallovers.phoneagent.R.drawable.ic_agent)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setCategory(Notification.CATEGORY_STATUS)
            .setGroup("vela_wireless_pairing_result")
            .setGroupAlertBehavior(Notification.GROUP_ALERT_ALL)
            .setContentIntent(openControl)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .build()
        runCatching { nm.notify(RESULT_NOTIFICATION_ID, notification) }
    }

    private fun postWaitingPairingNotification() {
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
        ensureNotificationChannel(nm)
        val openControl = buildOpenControlPendingIntent(NOTIFICATION_ID)
        val notification = Notification.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(com.dallovers.phoneagent.R.drawable.ic_agent)
            .setContentTitle("Vela 正在等待无线调试配对")
            .setContentText("请打开「开发者选项 → 无线调试 → 使用配对码配对设备」，发现后将在此通知直接填码")
            .setGroup("vela_wireless_pairing_waiting")
            .setContentIntent(openControl)
            .setOngoing(true)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, notification) }
    }

    private fun postPairingInputNotification(host: String, port: Int) {
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
        ensureNotificationChannel(nm)
        val remoteInput = RemoteInput.Builder(EXTRA_PAIRING_CODE)
            .setLabel("输入 6 位无线调试配对码")
            .build()
        val replyIntent = Intent(appContext, VelaWirelessPairingReceiver::class.java).apply {
            action = ACTION_PAIRING_REPLY
            putExtra(EXTRA_PAIRING_HOST, host)
            putExtra(EXTRA_PAIRING_PORT, port)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        val pendingIntent = PendingIntent.getBroadcast(appContext, 1001, replyIntent, flags)
        val action = Notification.Action.Builder(
            null,
            "输入 6 位配对码",
            pendingIntent,
        ).addRemoteInput(remoteInput).build()
        val openControl = buildOpenControlPendingIntent(NOTIFICATION_ID + 1)

        // Independent group key + CATEGORY_CALL prevents ColorOS/Android from bundling & hiding RemoteInput when other Vela notifications exist.
        val body = "端口 $port · 展开下方直接填 6 位配对码；如被其他通知遮挡，点此卡片也可回 Vela 直接输入"
        val notification = Notification.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(com.dallovers.phoneagent.R.drawable.ic_agent)
            .setContentTitle("已发现本机无线调试配对服务")
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setCategory(Notification.CATEGORY_CALL)
            .setGroup("vela_wireless_pairing_input_$port")
            .setGroupAlertBehavior(Notification.GROUP_ALERT_ALL)
            .setContentIntent(openControl)
            .addAction(action)
            .setOngoing(true)
            .setOnlyAlertOnce(false)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, notification) }
    }

    private fun buildOpenControlPendingIntent(requestCode: Int): PendingIntent {
        val intent = Intent(appContext, com.dallovers.phoneagent.MainActivity::class.java).apply {
            putExtra("openRoute", "control")
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return PendingIntent.getActivity(
            appContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun cancelPairingNotification() {
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
        runCatching { nm.cancel(NOTIFICATION_ID) }
    }

    private fun ensureNotificationChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Vela 无线副屏配对",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "用于在系统无线调试界面输入 6 位配对码及接收配对成功提醒"
            enableVibration(true)
        }
        nm.createNotificationChannel(channel)
    }

    private fun loadOrGenerateIdentity(): Pair<PrivateKey, X509Certificate> {
        if (keyFile.isFile && certFile.isFile) {
            val loaded = runCatching {
                val keyBytes = keyFile.readBytes()
                val kf = KeyFactory.getInstance("RSA")
                val privateKey = kf.generatePrivate(PKCS8EncodedKeySpec(keyBytes))
                val cf = CertificateFactory.getInstance("X.509")
                val cert = certFile.inputStream().use { cf.generateCertificate(it) as X509Certificate }
                privateKey to cert
            }.getOrNull()
            if (loaded != null) return loaded
        }
        identityDir.mkdirs()
        val keyPair = KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048, SecureRandom())
        }.generateKeyPair()
        val now = System.currentTimeMillis()
        val startDate = Date(now - TimeUnit.DAYS.toMillis(1))
        val endDate = Date(now + TimeUnit.DAYS.toMillis(365L * 30L))
        val subject = X500Principal("CN=Vela Wireless Display")
        val certBuilder = JcaX509v3CertificateBuilder(
            subject,
            BigInteger.valueOf(now),
            startDate,
            endDate,
            subject,
            keyPair.public,
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
        val cert = JcaX509CertificateConverter().getCertificate(certBuilder.build(signer))
        keyFile.writeBytes(keyPair.private.encoded)
        certFile.writeBytes(cert.encoded)
        return keyPair.private to cert
    }

    private class VelaAdbConnectionManager(
        private val key: PrivateKey,
        private val cert: X509Certificate,
    ) : AbsAdbConnectionManager() {
        init {
            api = Build.VERSION.SDK_INT
            setTimeout(10, TimeUnit.SECONDS)
        }

        override fun getPrivateKey(): PrivateKey = key
        override fun getCertificate(): Certificate = cert
        override fun getDeviceName(): String = "Vela"
    }

    companion object {
        const val CHANNEL_ID = "vela_wireless_pairing"
        const val NOTIFICATION_ID = 42081
        const val RESULT_NOTIFICATION_ID = 42082
        const val ACTION_PAIRING_REPLY = "com.dallovers.phoneagent.action.WIRELESS_PAIRING_REPLY"
        const val EXTRA_PAIRING_CODE = "pairing_code"
        const val EXTRA_PAIRING_HOST = "pairing_host"
        const val EXTRA_PAIRING_PORT = "pairing_port"

        @Volatile
        private var conscryptReady = false

        private fun ensureConscryptInstalled() {
            if (conscryptReady) return
            synchronized(this) {
                if (conscryptReady) return
                runCatching {
                    if (Security.getProvider("Conscrypt") == null) {
                        Security.insertProviderAt(Conscrypt.newProvider(), 1)
                    }
                }
                conscryptReady = true
            }
        }

        /** Pure JVM-testable bootstrap command for launching [VelaShellDaemonMain] under shell uid=2000. */
        internal fun buildDaemonBootstrapCommand(apkPath: String, token: String, port: Int): String {
            val safePath = apkPath.replace("'", "")
            val safeToken = token.filter { it.isLetterOrDigit() }
            require(safePath.isNotBlank()) { "APK 路径为空" }
            require(safeToken.length >= 16) { "守护进程认证令牌过短" }
            require(port in 1024..65535) { "守护进程端口无效: $port" }
            return "nohup env CLASSPATH='$safePath' app_process /system/bin --nice-name=vela_display_daemon " +
                "com.dallovers.phoneagent.secondary.VelaShellDaemonMain '$safeToken' $port >/dev/null 2>&1 </dev/null & echo VELA_DAEMON_LAUNCHED; exit"
        }
    }
}

/** Handles Direct-Reply 6-digit pairing code submissions from the notification shade. */
class VelaWirelessPairingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != VelaWirelessAdbClient.ACTION_PAIRING_REPLY) return
        val input = RemoteInput.getResultsFromIntent(intent)
        val code = input?.getCharSequence(VelaWirelessAdbClient.EXTRA_PAIRING_CODE)?.toString().orEmpty()
        val host = intent.getStringExtra(VelaWirelessAdbClient.EXTRA_PAIRING_HOST) ?: "127.0.0.1"
        val port = intent.getIntExtra(VelaWirelessAdbClient.EXTRA_PAIRING_PORT, -1)
        val pendingResult = goAsync()
        val app = context.applicationContext as? AgentApplication
        if (app == null) {
            pendingResult.finish()
            return
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                app.secondaryEngine.pairAndActivateWirelessChannel(host, port, code)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
