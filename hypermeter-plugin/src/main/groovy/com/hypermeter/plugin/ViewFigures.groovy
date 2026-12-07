package com.hypermeter.plugin

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * Shapes the result of loading a saved Hypermeter view (its KPI tiles and visualizations)
 * for the analytics page, using the view's report metadata for titles and formats.
 *
 * Pure logic with no HTTP or Morpheus dependencies, so it can be unit tested.
 */
class ViewFigures {

	static final int MAX_SERIES = 8
	static final int MAX_TABLE_ROWS = 50

	private static final Set<String> ACRONYMS = ['aws', 'gcp', 'kpi', 'vm', 'vms', 'cpu', 'ram', 'sku', 'mom', 'dbu', 'sla', 'id', 'eur', 'usd', 'it', 'macc'] as Set

	final Map<String, Map> members = [:]
	final String currencyDimension

	ViewFigures(Map viewMeta) {
		((viewMeta?.measures ?: []) + (viewMeta?.dimensions ?: [])).each { Map m -> members[m.name as String] = m }
		this.currencyDimension = pickCurrencyDimension(viewMeta?.measures ?: [], viewMeta?.dimensions ?: [])
	}

	/** Finds a view by its query name (for example view_0e00621a_...) in a space's report metadata. */
	static Map findView(Map spaceMeta, String viewName) {
		return (spaceMeta?.cubes ?: []).find { it.type == 'view' && it.name == viewName } as Map
	}

	/** The view's UUID, taken from its query name, for the API and links into the web app. */
	static String viewId(String viewName) {
		def m = viewName =~ /^view_([0-9a-f]{8})_([0-9a-f]{4})_([0-9a-f]{4})_([0-9a-f]{4})_([0-9a-f]{12})$/
		return m.matches() ? (1..5).collect { m.group(it) }.join('-') : null
	}

	// ---------------------------------------------------------------- requests

	/** Loads the view with its own saved period. */
	static Map defaultLoadBody() {
		return [initialExplorationSource: [version: 1, kind: 'default']]
	}

	/** Loads the view for a fixed date range, both days included. */
	static Map rangeLoadBody(LocalDate start, LocalDate end) {
		String from = "${start}T00:00:00.000Z"
		String to = "${end}T23:59:59.999Z"
		return [viewTime: [
			version : 1,
			rule    : [version: 1, kind: 'fixed-range', start: from, end: to],
			resolved: [version: 1, kind: 'range', start: from, end: to, status: 'unknown']
		]]
	}

	/** Widens a range to whole buckets of the view's time grain, which Hypermeter requires for fixed ranges. */
	static List<LocalDate> snapToGrain(LocalDate start, LocalDate end, String grain) {
		switch (grain) {
			case 'week':
				return [start.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), end.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))]
			case 'month':
				return [start.withDayOfMonth(1), end.with(TemporalAdjusters.lastDayOfMonth())]
			case 'quarter':
				LocalDate quarterEnd = end.withMonth(((end.monthValue - 1).intdiv(3) + 1) * 3)
				return [start.withMonth((start.monthValue - 1).intdiv(3) * 3 + 1).withDayOfMonth(1), quarterEnd.with(TemporalAdjusters.lastDayOfMonth())]
			case 'year':
				return [start.withDayOfYear(1), end.with(TemporalAdjusters.lastDayOfYear())]
			default:
				return [start, end]
		}
	}

	// ---------------------------------------------------------------- results

	Map shape(Map loaded) {
		List<Map> results = (loaded?.results ?: []) as List<Map>
		Map resolved = loaded?.exploration?.time?.resolved as Map
		return [
			period        : resolved ? [start: day(resolved.start), end: day(resolved.end), unit: resolved.unit, periodKey: resolved.periodKey] : null,
			availability  : availability(loaded?.exploration?.dataAvailability as Map),
			kpis          : results.findAll { it.kind == 'kpi' }.collect { kpi(it) },
			visualizations: results.findAll { it.kind == 'visualization' }.collect { visualization(it) }.findAll { it != null }
		]
	}

	private Map kpi(Map result) {
		Map k = result.kpi as Map
		if (result.status != 'success' || !k) {
			return [title: humanize(result.visualizationName as String), value: null, unavailable: true]
		}
		Map comparison = k.comparison as Map
		return [
			title             : k.label ?: humanize(result.visualizationName as String),
			value             : k.value,
			favorableDirection: k.favorableDirection,
			rankedMember      : k.rankedMember?.memberValue,
			comparison        : comparison ? [change: comparison.formattedAbsoluteChange, percent: number(comparison.percentChange), value: comparison.value] : null,
			target            : k.target ? [title: k.target.measure ? memberTitle(k.target.measure as String) : 'Target', value: k.target.value, difference: k.target.formattedDifference] : null
		]
	}

	private Map visualization(Map result) {
		String title = humanize(result.visualizationName as String)
		if (result.status != 'success') {
			return [name: result.visualizationName, title: title, type: 'unavailable']
		}
		Map query = result.cube?.query as Map ?: [:]
		List<Map> rows = (result.cube?.data ?: []) as List<Map>
		List<String> measures = (query.measures ?: []) as List<String>
		List<String> dims = (query.dimensions ?: []) as List<String>
		Map td = (query.timeDimensions ?: []).find { it.granularity } as Map
		String timeKey = td ? "${td.dimension}.${td.granularity}" : null
		List<String> notes = notes(result)

		// Hypermeter marks results it shows as tables; everything else over time is a chart.
		if (timeKey && rows.size() > 1 && measures && !result.table) {
			return trend(result.visualizationName as String, title, td.granularity as String, timeKey, measures, dims, rows, notes)
		}
		return table(result.visualizationName as String, title, timeKey, td?.granularity as String, measures, dims, rows, notes)
	}

	/** Hypermeter's own reasons for hidden values, and a hint when a table can be expanded. */
	private static List<String> notes(Map result) {
		List<String> notes = ((result.cube?.withheld_measures ?: [:]) as Map).values()
			.collect { Map w -> [w.detail, w.repair].findAll().join(' ') }
			.findAll()
			.unique()
			.collect { "Some values are hidden: ${it}" as String }
		if (result.table?.hierarchical && result.table?.hasMoreLevels) {
			notes << 'Hypermeter can break this table down further. Open the view in Hypermeter to expand it.'
		}
		return notes
	}

	private Map trend(String name, String title, String granularity, String timeKey, List<String> measures, List<String> dims, List<Map> rows, List<String> notes) {
		List<String> labelDims = dims.findAll { it != currencyDimension }
		Map<String, Map> series = [:]
		rows.each { Map r ->
			String t = day(r[timeKey])
			String group = labelDims.collect { r[it] ?: '(none)' }.join(' · ')
			measures.each { String m ->
				Double v = number(r[m])
				if (t && v != null) {
					String label = [group, measures.size() > 1 ? memberTitle(m) : null].findAll().join(' – ') ?: memberTitle(m)
					Map s = series.computeIfAbsent(label) { [label: label, format: format(m), currency: currencyOf(r), points: []] }
					s.points << [t: t, v: v]
				}
			}
		}
		List<Map> all = series.values().toList()
		all.each { it.points.sort { a, b -> a.t <=> b.t } }
		return [name: name, title: title, type: 'trend', granularity: granularity, notes: notes,
				series: all.take(MAX_SERIES), moreSeries: Math.max(0, all.size() - MAX_SERIES)]
	}

	private Map table(String name, String title, String timeKey, String granularity, List<String> measures, List<String> dims, List<Map> rows, List<String> notes) {
		List<Map> columns = []
		if (timeKey) {
			columns << [key: timeKey, title: granularity?.capitalize() ?: memberTitle(timeKey), type: 'time']
		}
		dims.findAll { it != currencyDimension || measures.every { format(it) != 'currency' } }.each { String d ->
			columns << [key: d, title: memberTitle(d), type: 'dimension']
		}
		measures.each { String m -> columns << [key: m, title: memberTitle(m), type: 'measure', format: format(m)] }

		List<Map> shaped = rows.take(MAX_TABLE_ROWS).collect { Map r ->
			[currency: currencyOf(r), cells: columns.collect { Map c ->
				c.type == 'measure' ? number(r[c.key]) : c.type == 'time' ? day(r[c.key]) : r[c.key]
			}]
		}
		return [name: name, title: title, type: 'table', columns: columns.collect { [title: it.title, type: it.type, format: it.format] },
				rows: shaped, truncated: rows.size() > MAX_TABLE_ROWS, notes: notes]
	}

	// ---------------------------------------------------------------- helpers

	private static Map availability(Map dataAvailability) {
		Map a = (dataAvailability?.availability ?: dataAvailability) as Map
		if (a == null || a.has_data == null) {
			return null
		}
		Map grain = dataAvailability?.grain as Map
		return a.has_data ? [hasData: true, earliest: day(a.earliest_bucket_start), latest: day(a.latest_bucket_end ?: a.latest_bucket_start),
							 grain: (grain?.base_grain ?: grain?.grain) as String] : [hasData: false]
	}

	String memberTitle(String member) {
		Map m = members[member]
		return (m?.shortTitle ?: m?.title ?: humanize(shortName(member))) as String
	}

	/** 'currency', 'percent' or 'number', from Hypermeter's value semantics and format. */
	String format(String member) {
		Map m = members[member]
		if (m?.meta?.hypermeter_value_semantics?.kind == 'currency') {
			return 'currency'
		}
		if (m?.formatDescription?.name == 'percent' || m?.format == 'percent') {
			return 'percent'
		}
		return 'number'
	}

	private String currencyOf(Map row) {
		return currencyDimension ? row[currencyDimension] as String : null
	}

	private static String pickCurrencyDimension(List measures, List dimensions) {
		Map currency = measures.collect { it.meta?.hypermeter_value_semantics }.find { it?.kind == 'currency' }?.currency as Map
		if (currency?.kind == 'dimension' && currency.member) {
			String member = currency.member as String
			Map dim = dimensions.find {
				it.title?.equalsIgnoreCase(member) || it.shortTitle?.equalsIgnoreCase(member) ||
					shortName(it.name as String).equalsIgnoreCase(member) || it.name == member
			} as Map
			if (dim) {
				return dim.name
			}
		}
		return dimensions.find { shortName(it.name as String) == 'currency' }?.name
	}

	static Double number(Object value) {
		if (value == null || value == '') {
			return null
		}
		try {
			return value as BigDecimal as Double
		} catch (Exception ignored) {
			return null
		}
	}

	static String day(Object timestamp) {
		return timestamp ? (timestamp as String).take(10) : null
	}

	/** Turns a name such as aws_daily_trend into "AWS daily trend". */
	static String humanize(String name) {
		if (!name) {
			return ''
		}
		List<String> words = name.replaceAll(/^__/, '').split(/[_\s]+/).findAll() as List<String>
		return words.withIndex().collect { String w, int i ->
			ACRONYMS.contains(w.toLowerCase()) ? w.toUpperCase() : i == 0 ? w.capitalize() : w
		}.join(' ')
	}

	static String shortName(String member) {
		return member?.contains('.') ? member.substring(member.indexOf('.') + 1) : member
	}
}
