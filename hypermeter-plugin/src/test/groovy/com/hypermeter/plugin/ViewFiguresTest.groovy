package com.hypermeter.plugin

import org.junit.Test

import java.time.LocalDate

class ViewFiguresTest {

	static final String V = 'view_0e00621a_6040_497a_b1f1_3413b9f899c8'

	static String m(String name) { "${V}.${name}" }

	static Map viewMeta() {
		Map currency = [hypermeter_value_semantics: [kind: 'currency', currency: [kind: 'dimension', member: 'Currency']]]
		[
			name      : V,
			type      : 'view',
			title     : 'Cloud cost overview',
			measures  : [
				[name: m('charge'), title: 'Charge', shortTitle: 'Charge', type: 'number', meta: currency],
				[name: m('charge_7d_avg'), title: 'Charge 7-day average', type: 'number', meta: currency],
				[name: m('charge_mom_pct'), title: 'Charge MoM %', type: 'number', formatDescription: [name: 'percent']],
				[name: m('customers'), title: 'Customers', type: 'number']
			],
			dimensions: [
				[name: m('currency'), title: 'Currency', type: 'string'],
				[name: m('customer'), title: 'Customer', type: 'string'],
				[name: m('provider'), title: 'Provider', type: 'string'],
				[name: m('__moment_start'), title: 'Moment Start', type: 'time']
			]
		]
	}

	static Map loaded() {
		[
			exploration: [
				time            : [resolved: [kind: 'period', start: '2026-10-01T00:00:00.000Z', end: '2026-10-31T23:59:59.999Z', unit: 'month', periodKey: '2026-10']],
				dataAvailability: [grain: [grain: 'day', base_grain: 'day'], availability: [has_data: true, earliest_bucket_start: '2026-09-01T00:00:00.000Z', latest_bucket_start: '2026-10-31T00:00:00.000Z']]
			],
			results    : [
				[visualizationName: 'aws_charge_kpi', kind: 'kpi', status: 'success',
				 kpi: [label: 'AWS charge - USD', value: '$1,919,725.99', favorableDirection: 'neutral',
					   comparison: [value: '$1,800,000.00', formattedAbsoluteChange: '+$119,725.99', percentChange: 6.65],
					   target: [measure: m('charge_7d_avg'), value: '$774,430.59', formattedDifference: '$1,145,295.40']]],
				[visualizationName: 'customers_kpi', kind: 'kpi', status: 'error'],
				[visualizationName: 'aws_daily_trend', kind: 'visualization', status: 'success',
				 cube: [query: [measures: [m('charge'), m('charge_7d_avg')], dimensions: [m('provider'), m('currency')],
								timeDimensions: [[dimension: m('__moment_start'), granularity: 'day']]],
						data : [
							[(m('__moment_start.day')): '2026-10-02T00:00:00.000', (m('provider')): 'AWS', (m('currency')): 'USD', (m('charge')): '20', (m('charge_7d_avg')): '15'],
							[(m('__moment_start.day')): '2026-10-01T00:00:00.000', (m('provider')): 'AWS', (m('currency')): 'USD', (m('charge')): '10', (m('charge_7d_avg')): null]
						]]],
				[visualizationName: 'top_customers', kind: 'visualization', status: 'success',
				 cube: [query: [measures: [m('charge'), m('charge_mom_pct')], dimensions: [m('customer'), m('currency')],
								timeDimensions: [[dimension: m('__moment_start')]]],
						data : [
							[(m('customer')): 'Acme', (m('currency')): 'USD', (m('charge')): '1366222.73', (m('charge_mom_pct')): '0.12'],
							[(m('customer')): null, (m('currency')): 'EUR', (m('charge')): '5', (m('charge_mom_pct')): null]
						]]],
				[visualizationName: 'broken_chart', kind: 'visualization', status: 'error']
			]
		]
	}

	@Test
	void shapesPeriodAndAvailability() {
		Map shaped = new ViewFigures(viewMeta()).shape(loaded())
		assert shaped.period == [start: '2026-10-01', end: '2026-10-31', unit: 'month', periodKey: '2026-10']
		assert shaped.availability == [hasData: true, earliest: '2026-09-01', latest: '2026-10-31', grain: 'day']
	}

	@Test
	void keepsHypermeterKpiFormattingAndMarksFailedKpis() {
		List kpis = new ViewFigures(viewMeta()).shape(loaded()).kpis
		assert kpis[0].title == 'AWS charge - USD'
		assert kpis[0].value == '$1,919,725.99'
		assert kpis[0].comparison == [change: '+$119,725.99', percent: 6.65d, value: '$1,800,000.00']
		assert kpis[0].target == [title: 'Charge 7-day average', value: '$774,430.59', difference: '$1,145,295.40']
		assert kpis[1] == [title: 'Customers KPI', value: null, unavailable: true]
	}

	@Test
	void timeSeriesBecomesTrendWithOneSeriesPerMeasure() {
		Map trend = new ViewFigures(viewMeta()).shape(loaded()).visualizations[0]
		assert trend.type == 'trend'
		assert trend.title == 'AWS daily trend'
		assert trend.granularity == 'day'
		assert trend.series*.label == ['AWS – Charge', 'AWS – Charge 7-day average']
		assert trend.series[0].points == [[t: '2026-10-01', v: 10d], [t: '2026-10-02', v: 20d]]
		assert trend.series[0].currency == 'USD'
		assert trend.series[0].format == 'currency'
		assert trend.series[1].points == [[t: '2026-10-02', v: 15d]]
	}

	@Test
	void groupedResultBecomesTableWithoutCurrencyColumn() {
		Map table = new ViewFigures(viewMeta()).shape(loaded()).visualizations[1]
		assert table.type == 'table'
		assert table.columns == [
			[title: 'Customer', type: 'dimension', format: null],
			[title: 'Charge', type: 'measure', format: 'currency'],
			[title: 'Charge MoM %', type: 'measure', format: 'percent']
		]
		assert table.rows == [
			[currency: 'USD', cells: ['Acme', 1366222.73d, 0.12d]],
			[currency: 'EUR', cells: [null, 5d, null]]
		]
		assert !table.truncated
	}

	@Test
	void hypermeterTableOverTimeStaysATableWithItsNotes() {
		Map l = [results: [[
			visualizationName: 'monthly_by_provider', kind: 'visualization', status: 'success',
			table            : [hierarchical: true, hasMoreLevels: true],
			cube             : [query            : [measures: [m('charge')], dimensions: [], timeDimensions: [[dimension: m('__moment_start'), granularity: 'month']]],
								data             : [[(m('__moment_start.month')): '2026-09-01T00:00:00.000', (m('charge')): null],
													[(m('__moment_start.month')): '2026-10-01T00:00:00.000', (m('charge')): null]],
								withheld_measures: [(m('charge')): [reason: 'mixed_currency', detail: 'These rows add up amounts in more than one currency.', repair: 'Add Currency as a row level.']]]
		]]]
		Map v = new ViewFigures(viewMeta()).shape(l).visualizations[0]
		assert v.type == 'table'
		assert v.columns*.title == ['Month', 'Charge']
		assert v.rows*.cells == [['2026-09-01', null], ['2026-10-01', null]]
		assert v.notes == [
			'Some values are hidden: These rows add up amounts in more than one currency. Add Currency as a row level.',
			'Hypermeter can break this table down further. Open the view in Hypermeter to expand it.'
		]
	}

	@Test
	void failedVisualizationIsMarkedUnavailable() {
		assert new ViewFigures(viewMeta()).shape(loaded()).visualizations[2] == [name: 'broken_chart', title: 'Broken chart', type: 'unavailable']
	}

	@Test
	void buildsLoadBodies() {
		assert ViewFigures.defaultLoadBody() == [initialExplorationSource: [version: 1, kind: 'default']]
		Map body = ViewFigures.rangeLoadBody(LocalDate.parse('2026-09-01'), LocalDate.parse('2026-10-31'))
		assert body.viewTime.rule == [version: 1, kind: 'fixed-range', start: '2026-09-01T00:00:00.000Z', end: '2026-10-31T23:59:59.999Z']
		assert body.viewTime.resolved.kind == 'range'
	}

	@Test
	void snapsRangesToWholeBuckets() {
		LocalDate s = LocalDate.parse('2026-11-04'), e = LocalDate.parse('2026-12-07')
		assert ViewFigures.snapToGrain(s, e, 'day')*.toString() == ['2026-11-04', '2026-12-07']
		assert ViewFigures.snapToGrain(s, e, 'week')*.toString() == ['2026-11-02', '2026-12-13']
		assert ViewFigures.snapToGrain(s, e, 'month')*.toString() == ['2026-11-01', '2026-12-31']
		assert ViewFigures.snapToGrain(s, e, 'quarter')*.toString() == ['2026-10-01', '2026-12-31']
		assert ViewFigures.snapToGrain(LocalDate.parse('2026-02-10'), LocalDate.parse('2026-05-01'), 'quarter')*.toString() == ['2026-01-01', '2026-06-30']
		assert ViewFigures.snapToGrain(s, e, 'year')*.toString() == ['2026-01-01', '2026-12-31']
	}

	@Test
	void availabilityEndsAtTheLastBucketsEnd() {
		Map l = [exploration: [dataAvailability: [grain: [grain: 'month', base_grain: 'month'], availability: [has_data: true,
			earliest_bucket_start: '2026-01-01T00:00:00.000Z', latest_bucket_start: '2026-12-01T00:00:00.000Z', latest_bucket_end: '2026-12-31T23:59:59.999']]]]
		assert new ViewFigures(viewMeta()).shape(l).availability == [hasData: true, earliest: '2026-01-01', latest: '2026-12-31', grain: 'month']
	}

	@Test
	void viewIdComesFromQueryName() {
		assert ViewFigures.viewId(V) == '0e00621a-6040-497a-b1f1-3413b9f899c8'
		assert ViewFigures.viewId('cube_0e00621a_6040_497a_b1f1_3413b9f899c8') == null
	}

	@Test
	void humanizesNames() {
		assert ViewFigures.humanize('gcp_actual_vs_expected') == 'GCP actual vs expected'
		assert ViewFigures.humanize('monthly_by_provider') == 'Monthly by provider'
		assert ViewFigures.humanize(null) == ''
	}

	@Test
	void emptyResponseShapesToEmptyLists() {
		Map shaped = new ViewFigures(viewMeta()).shape([:])
		assert shaped == [period: null, availability: null, kpis: [], visualizations: []]
	}
}
