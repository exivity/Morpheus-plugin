package com.hypermeter.plugin

import com.morpheusdata.core.MorpheusContext
import com.morpheusdata.core.Plugin
import groovy.json.JsonSlurper

/**
 * The plugin settings, read from Morpheus and normalised.
 */
class HypermeterSettings {

	private static final String UUID = /[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}/

	String url
	String username
	String password
	String organization
	String spaceId
	int defaultDays

	static HypermeterSettings load(Plugin plugin, MorpheusContext morpheus) {
		String raw = morpheus.getSettings(plugin).blockingGet()
		Map json = raw ? new JsonSlurper().parseText(raw) as Map : [:]
		return parse(json)
	}

	static HypermeterSettings parse(Map json) {
		HypermeterSettings s = new HypermeterSettings()
		String url = (json.hypermeterUrl as String)?.trim() ?: 'https://app.hypermeter.com'
		if (!url.startsWith('http')) {
			url = "https://${url}"
		}
		s.url = url.replaceAll('/+$', '')
		s.username = (json.hypermeterUsername as String)?.trim()
		s.password = json.hypermeterPassword as String
		s.organization = (json.hypermeterOrganization as String)?.trim()

		// The space setting takes an ID or a link such as .../orgs/acme-corp/spaces/<id>.
		String space = (json.hypermeterSpace as String)?.trim()
		if (space) {
			def link = space =~ "/orgs/([^/]+)/spaces/(${UUID})"
			if (link.find()) {
				s.organization = s.organization ?: link.group(1)
				s.spaceId = link.group(2).toLowerCase()
			} else if (space ==~ UUID) {
				s.spaceId = space.toLowerCase()
			}
		}
		// A full org link also works in the organization field.
		def orgLink = (s.organization ?: '') =~ '/orgs/([^/?#]+)'
		if (orgLink.find()) {
			s.organization = orgLink.group(1)
		}
		String days = ((json.defaultDateRange ?: '30') as String).trim()
		s.defaultDays = days.isInteger() && days.toInteger() >= 1 ? days.toInteger() : 30
		return s
	}

	/** What is missing, in words for the settings screen; empty when complete. */
	List<String> problems() {
		List<String> missing = []
		if (!username) missing << 'Hypermeter Username'
		if (!password) missing << 'Hypermeter Password'
		if (!organization) missing << 'Organization'
		return missing ? ["Fill in these plugin settings: ${missing.join(', ')}." as String] : []
	}

	HypermeterClient client() {
		return HypermeterClient.forSettings(url, username, password)
	}
}
