package com.hypermeter.plugin

import com.morpheusdata.core.Plugin
import com.morpheusdata.model.OptionType
import com.morpheusdata.model.Permission
import com.morpheusdata.model.User
import com.morpheusdata.views.HandlebarsRenderer

/**
 * Hypermeter Analytics plugin: shows the main figures of a Hypermeter view in Morpheus Analytics.
 */
class HypermeterPlugin extends Plugin {

	static final String PERMISSION_CODE = 'hypermeter-analytics'

	@Override
	String getCode() {
		return 'hypermeter-plugin'
	}

	@Override
	void initialize() {
		this.setName('Hypermeter Analytics')
		this.setDescription('Shows the main figures of Hypermeter views in Morpheus Analytics')
		this.setRenderer(new HandlebarsRenderer(this.classLoader))

		HypermeterAnalyticsProvider analyticsProvider = new HypermeterAnalyticsProvider(this, morpheus)
		this.pluginProviders.put(analyticsProvider.code, analyticsProvider)
		this.controllers.add(new HypermeterController(this, morpheus))

		this.settings << new OptionType(
			name: 'Hypermeter URL',
			code: 'hypermeterUrl',
			fieldName: 'hypermeterUrl',
			defaultValue: 'https://app.hypermeter.com',
			displayOrder: 0,
			fieldLabel: 'Hypermeter URL',
			helpText: 'Address of Hypermeter, for example https://app.hypermeter.com',
			required: true,
			inputType: OptionType.InputType.TEXT
		)
		this.settings << new OptionType(
			name: 'Hypermeter Username',
			code: 'hypermeterUsername',
			fieldName: 'hypermeterUsername',
			displayOrder: 1,
			fieldLabel: 'Hypermeter Username',
			helpText: 'Email of a Hypermeter account without MFA or organisation SSO',
			required: true,
			inputType: OptionType.InputType.TEXT
		)
		this.settings << new OptionType(
			name: 'Hypermeter Password',
			code: 'hypermeterPassword',
			fieldName: 'hypermeterPassword',
			displayOrder: 2,
			fieldLabel: 'Hypermeter Password',
			helpText: 'Password of the Hypermeter account',
			required: true,
			inputType: OptionType.InputType.PASSWORD
		)
		this.settings << new OptionType(
			name: 'Hypermeter Organization',
			code: 'hypermeterOrganization',
			fieldName: 'hypermeterOrganization',
			displayOrder: 3,
			fieldLabel: 'Organization',
			helpText: 'Organization name from your Hypermeter address, for example acme-corp in app.hypermeter.com/orgs/acme-corp',
			required: true,
			inputType: OptionType.InputType.TEXT
		)
		this.settings << new OptionType(
			name: 'Hypermeter Space',
			code: 'hypermeterSpace',
			fieldName: 'hypermeterSpace',
			displayOrder: 4,
			fieldLabel: 'Space (optional)',
			helpText: 'Space ID or space link to limit the views listed. Leave empty to list views from every space.',
			required: false,
			inputType: OptionType.InputType.TEXT
		)
		this.settings << new OptionType(
			name: 'Default Date Range',
			code: 'defaultDateRange',
			fieldName: 'defaultDateRange',
			defaultValue: '30',
			displayOrder: 5,
			fieldLabel: 'Default Date Range (days)',
			helpText: 'Number of days shown when the page first opens',
			required: true,
			inputType: OptionType.InputType.NUMBER
		)
	}

	@Override
	void onDestroy() {
		HypermeterClient.reset()
	}

	@Override
	List<Permission> getPermissions() {
		return [Permission.build('Hypermeter Analytics', PERMISSION_CODE, [Permission.AccessType.none, Permission.AccessType.full])]
	}

	/**
	 * Whether the user's role grants the Hypermeter Analytics permission. Morpheus answers
	 * "Unable to find page" for the figures route without it, so the page checks up front.
	 * When Morpheus does not pass the user's permissions, the route's own check decides.
	 */
	static boolean hasAccess(User user) {
		Map<String, String> permissions = user?.permissions
		if (permissions == null) {
			return true
		}
		String access = permissions[PERMISSION_CODE]
		return access != null && access != 'none'
	}
}
