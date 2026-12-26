package com.parchipos.app.printing

import android.os.Handler
import android.os.Looper
import com.parchipos.app.settings.Prefs
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * "Find my printer": looks for network thermal printers on the phone's own
 * Wi-Fi, so nobody has to type an IP address. Every address of the phone's
 * /24 is tried on the printer port (9100, raw ESC/POS) with a short timeout,
 * many at once; a printer answers within a fraction of a second.
 */
object PrinterScan {
    private val ui by lazy { Handler(Looper.getMainLooper()) }

    /** The phone's own address on the local network ("192.168.1.37"), or null when it isn't on Wi-Fi or a LAN. */
    fun localAddress(): String? = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }?.hostAddress
    } catch (_: Exception) {
        null
    }

    /** The other addresses of [own]'s /24, nearest first (printers are often given low or high fixed numbers). */
    fun candidates(own: String): List<String> {
        val parts = own.split('.')
        if (parts.size != 4) return emptyList()
        val prefix = parts.take(3).joinToString(".")
        val me = parts[3].toIntOrNull() ?: return emptyList()
        return (1..254).filter { it != me }.map { "$prefix.$it" }
    }

    /**
     * Tries every candidate on [port]. [onFound] runs on the main thread for each printer as
     * it answers; [onDone] once, with all of them, when the whole range has been tried.
     * Returns a cancel function.
     */
    fun scan(port: Int = Prefs.DEF_PRINTER_PORT, timeoutMs: Int = 350, onFound: (String) -> Unit, onDone: (List<String>) -> Unit): () -> Unit {
        val own = localAddress()
        val hosts = own?.let(::candidates).orEmpty()
        if (hosts.isEmpty()) { ui.post { onDone(emptyList()) }; return {} }
        val pool = Executors.newFixedThreadPool(48)
        val found = java.util.Collections.synchronizedList(ArrayList<String>())
        val left = AtomicInteger(hosts.size)
        for (h in hosts) pool.execute {
            if (open(h, port, timeoutMs)) { found += h; ui.post { onFound(h) } }
            if (left.decrementAndGet() == 0) {
                val all = found.sortedBy { it.substringAfterLast('.').toIntOrNull() ?: 0 }
                ui.post { onDone(all) }
            }
        }
        pool.shutdown()
        return { pool.shutdownNow() }
    }

    private fun open(host: String, port: Int, timeoutMs: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs); true }
    } catch (_: Exception) {
        false
    }
}
