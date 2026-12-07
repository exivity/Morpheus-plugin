package com.hypermeter.plugin

import groovy.util.logging.Slf4j

import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/**
 * Lists the views the plugin can show and loads the figures of one view.
 */
@Slf4j
class HypermeterService {

	// Hypermeter's default policy allows ranges of up to 1095 days.
	static final int MAX_RANGE_DAYS = 1095

	private final HypermeterSettings settings
	private final HypermeterClient client

	HypermeterService(HypermeterSettings settings) {
		this.settings = settings
		this.client = settings.client()
	}

	Map organization() {
		return client.resolveOrganization(settings.organization)
	}

	/** Spaces in scope: the configured one, or every space the account can see. */
	List<Map> spaces(String tenantId) {
		List<Map> all = client.listSpaces(tenantId)
		if (settings.spaceId) {
			List<Map> one = all.findAll { it.id == settings.spaceId }
			if (!one) {
				throw new HypermeterException("The configured space ${settings.spaceId} is not visible to this account in '${settings.organization}'.")
			}
			return one
		}
		return all
	}

	/** Views grouped by space, for the drop-down. Spaces that fail to load are reported, not fatal. */
	Map listViews() {
		Map org = organization()
		List<Map> groups = []
		List<String> warnings = []
		spaces(org.id as String).each { Map space ->
			try {
				Map meta = client.spaceMeta(org.id as String, space.id as String)
				List<Map> views = (meta.cubes ?: []).findAll { it.type == 'view' && ViewFigures.viewId(it.name as String) }.collect { Map v ->
					[key: "${space.id}:${v.name}" as String, title: v.title ?: v.name, description: v.description]
				}.sort { (it.title as String).toLowerCase() }
				if (views) {
					groups << [spaceId: space.id, spaceName: space.name, views: views]
				}
			} catch (HypermeterException e) {
				log.warn("Could not read views of Hypermeter space ${space.id}: ${e.message}")
				warnings << "Could not read the views of space '${space.name}'."
			}
		}
		return [organization: [id: org.id, name: org.name, urlIdentifier: org.urlIdentifier], groups: groups, warnings: warnings]
	}

	/**
	 * Main figures of one view as it is saved in Hypermeter: its KPI tiles and visualizations.
	 * Without dates the view uses its own saved period; otherwise the range given.
	 */
	Map figures(String viewKey, String startText, String endText) {
		Map body = ViewFigures.defaultLoadBody()
		if (startText || endText) {
			if (!startText || !endText) {
				throw new IllegalArgumentException('Choose both a start and an end date.')
			}
			LocalDate start = parseDate(startText)
			LocalDate end = parseDate(endText)
			if (start.isAfter(end)) {
				throw new IllegalArgumentException('The start date is after the end date.')
			}
			if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_RANGE_DAYS) {
				throw new IllegalArgumentException("Choose a date range of ${MAX_RANGE_DAYS} days or less.")
			}
			body = ViewFigures.rangeLoadBody(start, end)
		}

		def key = (viewKey ?: '') =~ /^([0-9a-f-]{36}):(view_[0-9a-f_]+)$/
		if (!key.matches() || !ViewFigures.viewId(key.group(2))) {
			throw new IllegalArgumentException('Choose a view.')
		}
		String spaceId = key.group(1)
		String viewName = key.group(2)

		Map org = organization()
		String tenantId = org.id as String
		if (!spaces(tenantId).any { it.id == spaceId }) {
			throw new IllegalArgumentException('That view is outside the spaces this plugin is set up for.')
		}
		Map view = ViewFigures.findView(client.spaceMeta(tenantId, spaceId), viewName)
		if (!view) {
			throw new IllegalArgumentException('That view no longer exists in Hypermeter. Reload the page.')
		}

		String viewId = ViewFigures.viewId(viewName)
		Map viewInfo = [view: [title: view.title, description: view.description, openUrl: openUrl(org, spaceId, viewName)]]
		ViewFigures figures = new ViewFigures(view)
		Map loaded
		try {
			loaded = client.loadView(tenantId, spaceId, viewId, body)
		} catch (HypermeterException e) {
			if (e.status != 400 || !body.viewTime) {
				throw e
			}
			// Hypermeter refuses ranges that reach past the dates it has data for.
			return viewInfo + rangeOutsideData(tenantId, spaceId, viewId, figures, parseDate(startText), parseDate(endText), e)
		}
		return viewInfo + figures.shape(loaded)
	}

	/**
	 * Hypermeter refuses ranges that are not whole buckets of the view's time grain (for example whole
	 * months) or that reach past its data. Widens the range to the grain and keeps the part with data;
	 * when none of it has data, returns an empty result with the view's data availability so the page
	 * can offer the latest period with data.
	 */
	private Map rangeOutsideData(String tenantId, String spaceId, String viewId, ViewFigures figures, LocalDate start, LocalDate end, HypermeterException original) {
		Map availability = figures.shape(client.loadView(tenantId, spaceId, viewId, ViewFigures.defaultLoadBody())).availability as Map
		if (!availability?.hasData || !availability.earliest || !availability.latest) {
			throw original
		}
		LocalDate earliest = LocalDate.parse(availability.earliest as String)
		LocalDate latest = LocalDate.parse(availability.latest as String)
		List<LocalDate> snapped = ViewFigures.snapToGrain(start, end, availability.grain as String)
		LocalDate from = snapped[0].isBefore(earliest) ? earliest : snapped[0]
		LocalDate to = snapped[1].isAfter(latest) ? latest : snapped[1]
		if (from.isAfter(to)) {
			return [period: [start: start.toString(), end: end.toString()], availability: availability, kpis: [], visualizations: []]
		}
		if (from == start && to == end) {
			throw original
		}
		Map shaped = figures.shape(client.loadView(tenantId, spaceId, viewId, ViewFigures.rangeLoadBody(from, to)))
		List<String> reasons = []
		if (snapped != [start, end]) {
			reasons << "this view works in whole ${availability.grain}s".toString()
		}
		if (from != snapped[0] || to != snapped[1]) {
			reasons << "Hypermeter has data from ${earliest} to ${latest}".toString()
		}
		shaped.notice = "${reasons.join(' and ').capitalize()}, so this shows ${from} to ${to}." as String
		return shaped
	}

	private String openUrl(Map org, String spaceId, String viewName) {
		String viewId = ViewFigures.viewId(viewName)
		return viewId ? "${settings.url}/orgs/${org.urlIdentifier}/spaces/${spaceId}/views/${viewId}" : null
	}

	private static LocalDate parseDate(String text) {
		try {
			return LocalDate.parse(text)
		} catch (DateTimeParseException ignored) {
			throw new IllegalArgumentException("'${text}' is not a date in YYYY-MM-DD format.")
		}
	}
}
