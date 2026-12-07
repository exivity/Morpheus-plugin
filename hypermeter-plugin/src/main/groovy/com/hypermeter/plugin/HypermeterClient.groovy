package com.hypermeter.plugin

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.util.logging.Slf4j

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/**
 * Talks to Hypermeter with a browser-style session.
 *
 * Hypermeter does not allow direct password grants, so this client signs in the way the
 * web app does: it walks the login form, keeps the session cookie and sends the CSRF token
 * on every write. This works only for accounts without MFA or an organisation SSO broker.
 * Swap this class for a client-credentials token client once Hypermeter issues one.
 */
@Slf4j
class HypermeterClient {

	private static final Map<String, HypermeterClient> CLIENTS = new ConcurrentHashMap<>()
	private static final long META_TTL_MS = 5 * 60 * 1000L
	private static final int MAX_LOGIN_STEPS = 5

	final String baseUrl
	private final String username
	private final String password
	private final HttpClient http
	private String csrfToken
	private Map sessionInfo
	private final Map<String, Map> metaCache = new ConcurrentHashMap<>()

	/** One client per URL and account, so the session is reused between page loads. */
	static HypermeterClient forSettings(String baseUrl, String username, String password) {
		String key = "${baseUrl}|${username}|${password.hashCode()}"
		return CLIENTS.computeIfAbsent(key) { new HypermeterClient(baseUrl, username, password) }
	}

	/** Drops cached clients, for example after the plugin settings change. */
	static void reset() {
		CLIENTS.clear()
	}

	HypermeterClient(String baseUrl, String username, String password) {
		this.baseUrl = baseUrl.replaceAll('/+$', '')
		this.username = username
		this.password = password
		CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER)
		this.http = HttpClient.newBuilder()
			.cookieHandler(cookies)
			.followRedirects(HttpClient.Redirect.NORMAL)
			.connectTimeout(Duration.ofSeconds(15))
			.build()
	}

	// ---------------------------------------------------------------- login

	synchronized void login() {
		csrfToken = null
		sessionInfo = null
		HttpResponse<String> resp = send(HttpRequest.newBuilder(URI.create("${baseUrl}/api/v1/auth/login")).GET())

		for (int step = 0; step < MAX_LOGIN_STEPS && isLoginPage(resp); step++) {
			String body = resp.body()
			String pageId = match(body, /"pageId":\s*"([^"]+)"/)
			String action = match(body, /"loginAction":\s*"([^"]+)"/)?.replace('\\/', '/')?.replace('&amp;', '&')
			String message = match(body, /"message":\s*\{[^}]*?"summary":\s*"([^"]*)"/)
			if (step > 0 && message) {
				throw new HypermeterException("Hypermeter login failed: ${message}")
			}
			if (!action) {
				throw new HypermeterException("Hypermeter login page has no form (page '${pageId}').")
			}
			Map<String, String> form
			switch (pageId) {
				case 'login-username':
					form = [username: username]
					break
				case 'login-password':
					form = [password: password]
					break
				case 'login':
					form = [username: username, password: password]
					break
				default:
					throw new HypermeterException("Hypermeter asked for a login step this plugin cannot complete ('${pageId}'). " +
						'Accounts with MFA or organisation SSO need a client ID and secret instead.')
			}
			resp = send(HttpRequest.newBuilder(URI.create(action))
				.header('Content-Type', 'application/x-www-form-urlencoded')
				.POST(HttpRequest.BodyPublishers.ofString(formEncode(form))))
		}

		if (isLoginPage(resp)) {
			throw new HypermeterException('Hypermeter login did not complete. Check the username and password.')
		}
		if (resp.uri().host != URI.create(baseUrl).host) {
			throw new HypermeterException("Hypermeter sent the login to ${resp.uri().host}, which looks like organisation SSO. " +
				'SSO accounts need a client ID and secret instead.')
		}
		Map session = fetchSession()
		if (!session?.authenticated) {
			throw new HypermeterException('Hypermeter login did not create a session. Check the username and password.')
		}
		log.info("Signed in to Hypermeter at ${baseUrl}")
	}

	private boolean isLoginPage(HttpResponse<String> resp) {
		return resp.uri().path.contains('/auth/realms/') && resp.body()?.contains('kcContext')
	}

	private Map fetchSession() {
		HttpResponse<String> resp = send(HttpRequest.newBuilder(URI.create("${baseUrl}/api/v1/auth/session"))
			.header('Accept', 'application/json').GET())
		if (resp.statusCode() != 200) {
			return null
		}
		Map session = new JsonSlurper().parseText(resp.body()) as Map
		csrfToken = session.csrfToken
		sessionInfo = session
		return session
	}

	/** Reads the session again, signing in again if it has expired. */
	private synchronized Map refreshSession() {
		Map session = fetchSession()
		if (!session) {
			login()
			session = sessionInfo
		}
		return session
	}

	// ---------------------------------------------------------------- API

	/** Finds the org whose URL name (for example "acme-corp") matches, and returns it. */
	Map resolveOrganization(String urlIdentifier) {
		List tenants = (ensureSession().tenants ?: []) as List
		Map tenant = tenants.find { it.urlIdentifier?.equalsIgnoreCase(urlIdentifier) } as Map
		if (!tenant) {
			// The org list is kept from sign-in; access granted since then only shows up in a fresh one.
			Map session = refreshSession()
			tenants = (session.tenants ?: []) as List
			tenant = tenants.find { it.urlIdentifier?.equalsIgnoreCase(urlIdentifier) } as Map
		}
		if (!tenant) {
			String known = tenants.collect { it.urlIdentifier }.join(', ')
			throw new HypermeterException("This account has no Hypermeter organization named '${urlIdentifier}'. Available: ${known ?: 'none'}.")
		}
		return tenant
	}

	List<Map> listSpaces(String tenantId) {
		List<Map> spaces = []
		int page = 1
		while (true) {
			Map resp = getJson("/api/v1/tenants/${tenantId}/space-discovery?page%5Bsize%5D=100&page%5Bnumber%5D=${page}")
			spaces.addAll((resp.items ?: []).collect { it.space as Map })
			int totalPages = (resp.page?.total_pages ?: 1) as int
			if (page >= totalPages) {
				break
			}
			page++
		}
		return spaces
	}

	/** Report metadata of a space: its cubes and views with their measures and dimensions. */
	Map spaceMeta(String tenantId, String spaceId) {
		String key = "${tenantId}/${spaceId}"
		Map cached = metaCache[key]
		if (cached && System.currentTimeMillis() - (cached.at as long) < META_TTL_MS) {
			return cached.meta as Map
		}
		Map meta = getJson("/api/v1/tenants/${tenantId}/spaces/${spaceId}/reports/meta")
		metaCache[key] = [at: System.currentTimeMillis(), meta: meta]
		return meta
	}

	/**
	 * Loads a saved view the way the web app shows it: its KPI tiles and visualizations,
	 * each with the query it ran and the resulting rows.
	 */
	Map loadView(String tenantId, String spaceId, String viewId, Map body) {
		return postJson("/api/v1/tenants/${tenantId}/spaces/${spaceId}/views/${viewId}/load", body)
	}

	// ---------------------------------------------------------------- HTTP

	private synchronized Map ensureSession() {
		if (!sessionInfo) {
			login()
		}
		return sessionInfo
	}

	private Map getJson(String path) {
		return requestJson(path) { HttpRequest.Builder b -> b.GET() }
	}

	private Map postJson(String path, Map body) {
		return requestJson(path) { HttpRequest.Builder b ->
			b.header('Content-Type', 'application/json')
				.POST(HttpRequest.BodyPublishers.ofString(JsonOutput.toJson(body), StandardCharsets.UTF_8))
		}
	}

	private Map requestJson(String path, Closure<HttpRequest.Builder> method) {
		ensureSession()
		HttpResponse<String> resp = sendApi(path, method)
		if (resp.statusCode() in [401, 403]) {
			// The session or CSRF token expired: sign in again once.
			login()
			resp = sendApi(path, method)
		}
		if (resp.statusCode() >= 400) {
			log.warn("Hypermeter returned HTTP ${resp.statusCode()} for ${path.replaceAll(/\?.*/, '')}")
			throw new HypermeterException("Hypermeter returned an error (HTTP ${resp.statusCode()}): ${errorText(resp.body())}", resp.statusCode())
		}
		return new JsonSlurper().parseText(resp.body()) as Map
	}

	private HttpResponse<String> sendApi(String path, Closure<HttpRequest.Builder> method) {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(baseUrl + path))
			.header('Accept', 'application/json')
			.timeout(Duration.ofSeconds(60))
		if (csrfToken) {
			b.header('x-csrf-token', csrfToken)
		}
		return send(method.call(b) as HttpRequest.Builder)
	}

	private HttpResponse<String> send(HttpRequest.Builder builder) {
		try {
			return http.send(builder.timeout(Duration.ofSeconds(60)).build(), HttpResponse.BodyHandlers.ofString())
		} catch (IOException e) {
			throw new HypermeterException("Could not reach Hypermeter at ${baseUrl}: ${e.message}", e)
		}
	}

	private static String errorText(String body) {
		try {
			Map json = new JsonSlurper().parseText(body) as Map
			return json.errors?.getAt(0)?.detail ?: json.error?.message ?: json.error ?: json.message ?: body?.take(200)
		} catch (Exception ignored) {
			return body?.take(200)
		}
	}

	private static String match(String text, String regex) {
		def m = text =~ regex
		return m.find() ? m.group(1) : null
	}

	private static String formEncode(Map<String, String> form) {
		return form.collect { k, v ->
			URLEncoder.encode(k, StandardCharsets.UTF_8) + '=' + URLEncoder.encode(v ?: '', StandardCharsets.UTF_8)
		}.join('&')
	}
}

class HypermeterException extends RuntimeException {
	/** The HTTP status Hypermeter answered with, when the error came from its API. */
	final Integer status

	HypermeterException(String message) {
		super(message)
	}

	HypermeterException(String message, Integer status) {
		super(message)
		this.status = status
	}

	HypermeterException(String message, Throwable cause) {
		super(message, cause)
	}
}
