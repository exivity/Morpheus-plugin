package com.hypermeter.plugin

import com.morpheusdata.core.MorpheusContext
import com.morpheusdata.core.Plugin
import com.morpheusdata.core.providers.AbstractAnalyticsProvider
import com.morpheusdata.model.User
import com.morpheusdata.response.ServiceResponse
import com.morpheusdata.views.HTMLResponse
import com.morpheusdata.views.ViewModel
import groovy.json.JsonOutput
import groovy.util.logging.Slf4j

/**
 * The Hypermeter page under Morpheus Analytics. It renders the view picker; the figures
 * are fetched from {@link HypermeterController} when a view is chosen.
 */
@Slf4j
class HypermeterAnalyticsProvider extends AbstractAnalyticsProvider {

	Plugin plugin
	MorpheusContext morpheusContext

	HypermeterAnalyticsProvider(Plugin plugin, MorpheusContext context) {
		this.plugin = plugin
		this.morpheusContext = context
	}

	static final String NO_ACCESS = 'Your Morpheus role does not have the Hypermeter Analytics permission. Ask an administrator to set it to Full under Administration > Roles, then sign out and back in.'

	@Override
	String getCode() {
		return 'hypermeter-analytics'
	}

	@Override
	String getName() {
		return 'Hypermeter'
	}

	@Override
	String getCategory() {
		return 'FinOps Analytics'
	}

	@Override
	String getDescription() {
		return 'Main figures of Hypermeter views'
	}

	@Override
	Boolean getMasterTenantOnly() {
		return false
	}

	@Override
	Boolean getSubTenantOnly() {
		return false
	}

	@Override
	Integer getDisplayOrder() {
		return 0
	}

	@Override
	MorpheusContext getMorpheus() {
		return morpheusContext
	}

	@Override
	ServiceResponse<Map<String, Object>> loadData(User user, Map<String, Object> opts) {
		Map<String, Object> data = [:]
		if (!HypermeterPlugin.hasAccess(user)) {
			data.error = NO_ACCESS
			return ServiceResponse.success(data)
		}
		try {
			HypermeterSettings settings = HypermeterSettings.load(plugin, morpheus)
			data.defaultDays = settings.defaultDays
			data.organizationSetting = settings.organization
			List<String> problems = settings.problems()
			if (problems) {
				data.error = problems[0]
			} else {
				Map listing = new HypermeterService(settings).listViews()
				data.organization = listing.organization
				data.groups = listing.groups
				data.warnings = listing.warnings
				if (!listing.groups) {
					data.error = "No views found in the Hypermeter organization '${settings.organization}'."
				}
			}
		} catch (HypermeterException e) {
			log.warn("Hypermeter analytics could not load: ${e.message}")
			data.error = e.message
		} catch (Exception e) {
			log.error('Hypermeter analytics failed to load', e)
			data.error = "Unexpected error: ${e.message}"
		}
		return ServiceResponse.success(data)
	}

	@Override
	HTMLResponse renderTemplate(User user, Map<String, Object> data, Map<String, Object> opts) {
		Map<String, Object> model = [:]
		model.nonce = morpheus.getWebRequest().getNonceToken()
		model.error = data?.error
		model.organizationName = data?.organization?.name ?: data?.organizationSetting
		// Passed to the page script as JSON; "</" is escaped so it cannot close the script tag.
		model.bootJson = JsonOutput.toJson([
			groups     : data?.groups ?: [],
			warnings   : data?.warnings ?: [],
			defaultDays: data?.defaultDays ?: 30
		]).replace('</', '<\\/')

		ViewModel<Map> viewModel = new ViewModel<>()
		viewModel.object = model
		return getRenderer().renderTemplate('hbs/hypermeterAnalytics', viewModel)
	}
}
