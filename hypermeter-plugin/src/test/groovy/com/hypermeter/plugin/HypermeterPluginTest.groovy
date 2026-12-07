package com.hypermeter.plugin

import com.morpheusdata.model.User
import org.junit.Test

class HypermeterPluginTest {

	@Test
	void accessNeedsThePermissionAboveNone() {
		assert HypermeterPlugin.hasAccess(new User(permissions: ['hypermeter-analytics': 'full']))
		assert !HypermeterPlugin.hasAccess(new User(permissions: ['hypermeter-analytics': 'none']))
		assert !HypermeterPlugin.hasAccess(new User(permissions: ['admin-cm': 'full']))
		assert HypermeterPlugin.hasAccess(new User())
	}
}
