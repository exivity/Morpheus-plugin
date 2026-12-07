package com.hypermeter.plugin

import com.morpheusdata.core.MorpheusContext
import com.morpheusdata.core.Plugin
import com.morpheusdata.model.Permission
import com.morpheusdata.views.JsonResponse
import com.morpheusdata.views.ViewModel
import com.morpheusdata.web.PluginController
import com.morpheusdata.web.Route
import groovy.util.logging.Slf4j

/**
 * JSON endpoint behind the analytics page: /plugin/hypermeter/figures
 */
@Slf4j
class HypermeterController implements PluginController {

	Plugin plugin
	MorpheusContext morpheus

	HypermeterController(Plugin plugin, MorpheusContext morpheus) {
		this.plugin = plugin
		this.morpheus = morpheus
	}

	@Override
	String getCode() {
		return 'hypermeter-controller'
	}

	@Override
	String getName() {
		return 'Hypermeter Controller'
	}

	@Override
	List<Route> getRoutes() {
		return [
			Route.build('/hypermeter/figures', 'figures', Permission.build(HypermeterPlugin.PERMISSION_CODE, 'full'))
		]
	}

	def figures(ViewModel<Map> model) {
		def request = model.request
		log.info("Hypermeter figures requested for view ${request.getParameter('view')}")
		if (!HypermeterPlugin.hasAccess(model.user)) {
			return error(HypermeterAnalyticsProvider.NO_ACCESS)
		}
		try {
			HypermeterSettings settings = HypermeterSettings.load(plugin, morpheus)
			List<String> problems = settings.problems()
			if (problems) {
				return error(problems[0])
			}
			Map result = new HypermeterService(settings).figures(
				request.getParameter('view'),
				request.getParameter('start'),
				request.getParameter('end')
			)
			return JsonResponse.of([success: true] + result)
		} catch (IllegalArgumentException | HypermeterException e) {
			return error(e.message)
		} catch (Exception e) {
			log.error('Hypermeter figures failed', e)
			return error("Unexpected error: ${e.message}")
		}
	}

	private static JsonResponse error(String message) {
		return JsonResponse.of([success: false, message: message])
	}
}
