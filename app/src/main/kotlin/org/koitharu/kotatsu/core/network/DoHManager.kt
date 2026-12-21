package org.koitharu.kotatsu.core.network

import okhttp3.Cache
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import org.koitharu.kotatsu.core.logs.breadcrumb
import org.koitharu.kotatsu.core.prefs.AppSettings
import org.koitharu.kotatsu.core.util.ext.printStackTraceDebug
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

class DoHManager(
	cache: Cache,
	private val settings: AppSettings,
	private val connectionHealth: ConnectionHealth,
) : Dns {

	private val bootstrapClient by lazy {
		OkHttpClient.Builder()
			.cache(cache)
			// The resolver's idle connection goes stale on mobile networks like any other, and then every lookup
			// waited out the read timeout. Sharing the app's pool gives it the same short keep-alive and the same
			// eviction on network change and sleep; connections are keyed by address, so nothing is mixed up.
			.connectionPool(connectionHealth.connectionPool)
			.connectTimeout(DOH_CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
			.addInterceptor(StaleConnectionInterceptor(connectionHealth, stallTimeoutMs = DOH_STALL_TIMEOUT_MS))
			.build()
	}

	private var cachedDelegate: Dns? = null
	private var cachedProvider: DoHProvider? = null

	override fun lookup(hostname: String): List<InetAddress> {
		val delegate = getDelegate()
		return try {
			delegate.lookup(hostname)
		} catch (e: UnknownHostException) {
			// fallback
			Dns.SYSTEM.lookup(hostname)
		} catch (e: IOException) {
			// OkHttp 5's resolver passes on the transport failure itself (a timeout, a refused connection) instead
			// of wrapping it in UnknownHostException, so it used to skip the fallback and fail the request.
			if (delegate === Dns.SYSTEM) throw e
			breadcrumb("Network") { "DoH lookup of $hostname failed ($e), using the system resolver" }
			try {
				Dns.SYSTEM.lookup(hostname)
			} catch (fallbackError: UnknownHostException) {
				fallbackError.addSuppressed(e)
				throw fallbackError
			}
		}
	}

	@Synchronized
	private fun getDelegate(): Dns {
		var delegate = cachedDelegate
		val provider = settings.dnsOverHttps
		if (delegate == null || provider != cachedProvider) {
			delegate = createDelegate(provider)
			cachedDelegate = delegate
			cachedProvider = provider
		}
		return delegate
	}

	private fun createDelegate(provider: DoHProvider): Dns = when (provider) {
		DoHProvider.NONE -> Dns.SYSTEM
		DoHProvider.GOOGLE -> doh(
			url = "https://dns.google/dns-query",
			"8.8.4.4",
			"8.8.8.8",
			"2001:4860:4860::8888",
			"2001:4860:4860::8844",
		)

		DoHProvider.CLOUDFLARE -> doh(
			url = "https://cloudflare-dns.com/dns-query",
			"162.159.36.1",
			"162.159.46.1",
			"1.1.1.1",
			"1.0.0.1",
			"162.159.132.53",
			"2606:4700:4700::1111",
			"2606:4700:4700::1001",
			"2606:4700:4700::0064",
			"2606:4700:4700::6400",
		)

		DoHProvider.ADGUARD -> doh(
			url = "https://dns-unfiltered.adguard.com/dns-query",
			"94.140.14.140",
			"94.140.14.141",
			"2a10:50c0::1:ff",
			"2a10:50c0::2:ff",
		)

		DoHProvider.QUAD9 -> doh(
			url = "https://dns.quad9.net/dns-query",
			"9.9.9.9",
			"149.112.112.112",
			"2620:fe::fe",
			"2620:fe::9",
		)

		DoHProvider.ALIDNS -> doh(
			url = "https://dns.alidns.com/dns-query",
			"223.5.5.5",
			"223.6.6.6",
			"2400:3200::1",
			"2400:3200:baba::1",
		)

		DoHProvider.DNSPOD -> doh(
			url = "https://doh.pub/dns-query",
			"1.12.12.12",
			"120.53.53.53",
		)

		DoHProvider.THREE_SIXTY -> doh(
			url = "https://doh.360.cn/dns-query",
			"101.226.4.6",
			"218.30.118.6",
			"123.125.81.6",
			"140.207.198.6",
			"180.163.249.75",
			"101.199.113.208",
			"36.99.170.86",
		)

		DoHProvider.QUAD101 -> doh(
			url = "https://dns.twnic.tw/dns-query",
			"101.101.101.101",
			"2001:de4::101",
			"2001:de4::102",
		)

		DoHProvider.MULLVAD -> doh(
			url = "https://dns.mullvad.net/dns-query",
			"194.242.2.2",
			"2a07:e340::2",
		)

		DoHProvider.CONTROLD -> doh(
			url = "https://freedns.controld.com/p0",
			"76.76.2.0",
			"76.76.10.0",
			"2606:1a40::",
			"2606:1a40:1::",
		)

		DoHProvider.NJALLA -> doh(
			url = "https://dns.njal.la/dns-query",
			"95.215.19.53",
			"2001:67c:2354:2::53",
		)

		DoHProvider.SHECAN -> doh(
			url = "https://free.shecan.ir/dns-query",
			"178.22.122.100",
			"185.51.200.2",
		)

		// Bootstrap via its Cloudflare anycast IPs — without them this provider only worked when
		// the system DNS could already resolve v.recipes.
		DoHProvider.ZERO_MS -> doh(
			url = "https://v.recipes/dns-query",
			"104.26.0.241",
			"104.26.1.241",
			"172.67.69.243",
		)
	}

	private fun doh(
		url: String,
		vararg bootstrapHosts: String,
	): Dns = DnsOverHttps.Builder().client(bootstrapClient)
		.url(url.toHttpUrl())
		.resolvePrivateAddresses(true)
		.bootstrapDnsHosts(bootstrapHosts.mapNotNull(::tryGetByIp))
		.build()

	private fun tryGetByIp(ip: String): InetAddress? = try {
		InetAddress.getByName(ip)
	} catch (e: UnknownHostException) {
		e.printStackTraceDebug()
		null
	}

	private companion object {

		/** A lookup answers in well under a second; a resolver that doesn't connect in 5 s is unreachable. */
		const val DOH_CONNECT_TIMEOUT_S = 5L

		/** Same idea as the main client's stall timeout, scaled to how fast a DNS answer should be. */
		const val DOH_STALL_TIMEOUT_MS = 4_000
	}
}
