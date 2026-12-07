package com.hypermeter.plugin

import org.junit.Test

class HypermeterSettingsTest {

	static final String SPACE = '11111111-2222-4333-8444-555555555555'

	@Test
	void normalisesUrlAndDefaults() {
		HypermeterSettings s = HypermeterSettings.parse([hypermeterUrl: 'app.hypermeter.com/', hypermeterOrganization: ' acme-corp '])
		assert s.url == 'https://app.hypermeter.com'
		assert s.organization == 'acme-corp'
		assert s.spaceId == null
		assert s.defaultDays == 30
	}

	@Test
	void acceptsSpaceIdOrSpaceLink() {
		assert HypermeterSettings.parse([hypermeterSpace: SPACE]).spaceId == SPACE

		HypermeterSettings s = HypermeterSettings.parse([hypermeterSpace: "https://app.hypermeter.com/orgs/acme-corp/spaces/${SPACE}"])
		assert s.spaceId == SPACE
		assert s.organization == 'acme-corp'

		HypermeterSettings explicitOrg = HypermeterSettings.parse([hypermeterOrganization: 'example-org', hypermeterSpace: "https://app.hypermeter.com/orgs/acme-corp/spaces/${SPACE}"])
		assert explicitOrg.organization == 'example-org'

		assert HypermeterSettings.parse([hypermeterSpace: 'not a space']).spaceId == null
	}

	@Test
	void acceptsOrganizationLink() {
		assert HypermeterSettings.parse([hypermeterOrganization: 'https://app.hypermeter.com/orgs/acme-corp']).organization == 'acme-corp'
	}

	@Test
	void reportsMissingSettings() {
		assert HypermeterSettings.parse([:]).problems() == ['Fill in these plugin settings: Hypermeter Username, Hypermeter Password, Organization.']
		assert HypermeterSettings.parse([hypermeterUsername: 'a', hypermeterPassword: 'b', hypermeterOrganization: 'acme-corp']).problems() == []
	}

	@Test
	void badDateRangeFallsBackTo30() {
		assert HypermeterSettings.parse([defaultDateRange: 'abc']).defaultDays == 30
		assert HypermeterSettings.parse([defaultDateRange: '0']).defaultDays == 30
		assert HypermeterSettings.parse([defaultDateRange: '90']).defaultDays == 90
	}
}
