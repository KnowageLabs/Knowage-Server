const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const vm = require("node:vm");

const webapp = path.resolve(__dirname, "..", "..", "main", "webapp");
const sources = path.join(webapp, "js", "src", "angular_1.4", "cockpit");
const serviceSource = fs.readFileSync(path.join(sources, "services", "cockpitModule_datasetPreview.js"), "utf8");
const widgetSource = fs.readFileSync(path.join(sources, "directives", "cockpit-widget", "cockpitWidget.js"), "utf8");
const copy = value => value === undefined ? undefined : JSON.parse(JSON.stringify(value));
const dataset = {label: "Preview / details", id: {dsId: 42}, parameters: [{name: "year"}]};
const parameters = [{name: "year", type: "Number", value: [2025, 2026]}];
const data = {
	metaData: {fields: ["recNo", {name: "column_1", header: "Year", type: "int"}]},
	rows: [{column_1: 2026}], results: 31,
};

function harness() {
	let Constructor, dialog, options, destroy;
	const requests = [];
	const scope = {$on: (name, callback) => { destroy = callback; }, $evalAsync: callback => callback()};
	const angular = {
		copy, equals: (a, b) => JSON.stringify(a) === JSON.stringify(b), element: value => value,
		module: () => ({service: (name, constructor) => { Constructor = constructor; }}),
	};
	vm.runInNewContext(serviceSource, {
		angular, document: {body: {}},
		agGrid: {Grid: function(element, grid) {
			options = grid;
			grid.api = {
				showLoadingOverlay() {}, hideOverlay() {}, showNoRowsOverlay() {},
				setColumnDefs(value) { this.columns = copy(value); },
				setRowData(value) { this.rows = copy(value); },
				getSortModel() { return this.sort || []; },
				destroy() { this.destroyed = true; },
			};
		}},
	});
	const http = {post(url, body) {
		let resolve, reject;
		const promise = new Promise((ok, fail) => { resolve = ok; reject = fail; });
		requests.push({url, body: copy(body), resolve, reject});
		return promise;
	}};
	const mdDialog = {
		show(value) {
			dialog = value;
			value.controller.at(-1)(scope);
			return Promise.resolve();
		},
		hide() { destroy(); },
	};
	const service = new Constructor(http, mdDialog,
		{externalBasePath: "/knowage", dynamicResourcesEnginePath: "/cockpit/js/src"},
		{load: key => key});
	service.open(dataset, parameters);
	return {
		scope, requests, dialog,
		init() { dialog.onComplete(scope, [{querySelector: () => ({})}]); },
		get grid() { return options; },
	};
}

async function respond(request, response = data) {
	request.resolve({data: copy(response)});
	await new Promise(resolve => setImmediate(resolve));
}

test("native dialog loads dataset data directly and snapshots bound parameters", async () => {
	const h = harness();
	assert.match(h.dialog.templateUrl, /datasetPreviewDialog\.html$/);
	h.init();
	assert.equal(h.requests[0].url, "/knowage/restful-services/2.0/datasets/Preview%20%2F%20details/preview");
	assert.deepEqual(h.requests[0].body, {start: 0, limit: 15, pars: parameters});
	await respond(h.requests[0]);
	assert.deepEqual(h.grid.api.columns, [{headerName: "Year", field: "column_1", tooltipField: "column_1"}]);
	assert.deepEqual(h.grid.api.rows, data.rows);
	assert.equal(h.scope.total, 31);
	assert.equal(h.scope.end, 15);
	h.requests[0].body.pars[0].value.push(2000);
	h.scope.loadPage(15);
	assert.deepEqual(h.requests[1].body.pars, parameters);
	await respond(h.requests[1]);
	assert.equal(h.scope.start, 15);
	assert.equal(h.scope.end, 30);
});

test("sorting uses dataset headers, resets pagination, and supports clearing the sort", async () => {
	const h = harness();
	h.init();
	await respond(h.requests[0]);
	h.scope.loadPage(30);
	await respond(h.requests[1]);
	assert.equal(h.scope.end, 31);
	h.grid.api.sort = [{colId: "column_1", sort: "desc"}];
	h.grid.onSortChanged();
	assert.deepEqual(h.requests[2].body.sorting, {column: "Year", order: "desc"});
	assert.equal(h.requests[2].body.start, 0);
	await respond(h.requests[2]);
	h.grid.api.sort = [];
	h.grid.onSortChanged();
	assert.equal(h.requests[3].body.sorting, undefined);
	await respond(h.requests[3]);
});

test("CSV and Excel exports retain bound parameters and report errors", async () => {
	const h = harness();
	h.init();
	await respond(h.requests[0]);
	h.scope.exportDataset("csv");
	assert.equal(h.requests[1].url, "/knowage/restful-services/2.0/export/dataset/42/csv");
	assert.deepEqual(h.requests[1].body, {parameters});
	await respond(h.requests[1]);
	assert.match(h.scope.message, /download has started/);
	h.scope.exportDataset("xls");
	assert.equal(h.requests[2].url, "/knowage/restful-services/2.0/export/dataset/42/xls");
	await respond(h.requests[2], {errors: [{message: "Export unavailable"}]});
	assert.equal(h.scope.error, "Export unavailable");
});

test("failed requests clear stale rows and leave the dialog usable", async () => {
	const h = harness();
	h.init();
	await respond(h.requests[0], {errors: [{message: "Invalid parameters"}]});
	assert.equal(h.scope.error, "Invalid parameters");
	assert.deepEqual(h.grid.api.rows, []);
	assert.equal(h.scope.loading, false);
	h.scope.loadPage(0);
	h.requests[1].reject({data: {errors: [{message: "Access denied"}]}});
	await new Promise(resolve => setImmediate(resolve));
	assert.equal(h.scope.error, "Access denied");
	h.scope.loadPage(0);
	await respond(h.requests[2], {...data, results: 0, rows: []});
	assert.equal(h.scope.error, null);
	assert.equal(h.scope.total, 0);
	assert.equal(h.scope.end, 0);
});

test("late responses cannot overwrite newer data or update a closed grid", async () => {
	const h = harness();
	h.init();
	h.scope.loadPage(15);
	await respond(h.requests[1]);
	await respond(h.requests[0], {...data, rows: [{column_1: 1999}]});
	assert.equal(h.scope.start, 15);
	assert.deepEqual(h.grid.api.rows, data.rows);
	h.scope.loadPage(30);
	h.scope.closePreview();
	assert.equal(h.grid.api.destroyed, true);
	await respond(h.requests[2], {...data, rows: [{column_1: 2000}]});
	assert.deepEqual(h.grid.api.rows, data.rows);
});

const uglify = require(require.resolve("uglify-js", {paths: [webapp]}));
function widgetFunction(name, context) {
	let expression;
	uglify.parse(widgetSource).walk(new uglify.TreeWalker(function(node) {
		if (node instanceof uglify.AST_Assign && node.left.print_to_string() === "$scope." + name) {
			expression = node.right.print_to_string();
		}
	}));
	assert(expression, "Widget function not found: " + name);
	return vm.runInNewContext("(" + expression + ")", context);
}

function widgetHarness(settings, type = "table") {
	const previews = [], downloads = [];
	const scope = {
		ngModel: {type, cross: {preview: settings}, content: {columnSelectedOfDataset: [{alias: "year", aliasToShow: "Year"}]}},
		getDataset: () => dataset,
	};
	const context = {
		$scope: scope,
		angular: {copy, fromJson: JSON.parse},
		cockpitModule_datasetServices: {
			getDatasetById: () => dataset, getDatasetParameters: () => [], getParametersAsString: () => "{}",
		},
		cockpitModule_datasetPreview: {open: (...args) => { previews.push(copy(args)); return Promise.resolve(); }},
		cockpitModule_analyticalDrivers: {par_year: ["2025", "2026"]},
		cockpitModule_utilstServices: {getMultiValueParameterArray: value => value},
		cockpitModule_template: {configuration: {filters: {source: {month: [10, 11]}}}},
		sbiModule_config: {externalBasePath: "/knowage"},
		PREVIEWBACKGROUND: "/restful-services/2.0/export/dataset/",
		$http: {post: (...args) => { downloads.push(copy(args)); return Promise.resolve({}); }},
		popupMessage() {},
	};
	scope.checkPreviewParameters = widgetFunction("checkPreviewParameters", context);
	scope.doSelection = widgetFunction("doSelection", context);
	return {scope, previews, downloads};
}

test("cockpit interactions use the native preview and preserve static, driver, row and selection bindings", async () => {
	const settings = {enable: true, dataset: 42, previewType: "allRow", parameters: [
		{name: "static", bindType: "static", value: "fixed"},
		{name: "driver", bindType: "driver", driver: "par_year"},
		{name: "row", bindType: "dynamic", column: "year"},
		{name: "selection", bindType: "selection", dataset: "source", column: "month"},
	]};
	const h = widgetHarness(settings);
	await h.scope.doSelection("Year", 2026, null, null, {year: 2026});
	assert.equal(h.previews.length, 1);
	assert.deepEqual(h.previews[0][1].map(item => item.value), ["fixed", ["2025", "2026"], 2026, [10, 11]]);
	assert.equal(h.downloads.length, 0);
	assert.equal(settings.parameters[2].value, undefined);
});

test("single-column and icon interactions retain their trigger behavior", async () => {
	const single = widgetHarness({enable: true, dataset: 42, previewType: "singleColumn", column: "year", parameters: []});
	await single.scope.doSelection("Other", 1, null, null, {}, false, undefined, false, "cross");
	assert.equal(single.previews.length, 0);
	await single.scope.doSelection("Year", 2026, null, null, {});
	assert.equal(single.previews.length, 1);
	const icon = widgetHarness({enable: true, dataset: 42, previewType: "icon", parameters: []});
	await icon.scope.doSelection(null, null, null, null, {});
	assert.equal(icon.previews.length, 1);
});

test("chart previews bind the clicked value and direct download bypasses the dialog", async () => {
	const settings = {enable: true, dataset: 42, background: true, backgroundFormat: "xls",
		parameters: [{name: "year", bindType: "dynamic"}]};
	const h = widgetHarness(settings, "chart");
	await h.scope.doSelection("Year", 2026, null, null, {});
	assert.equal(h.previews.length, 0);
	assert.deepEqual(h.downloads, [["/knowage/restful-services/2.0/export/dataset/42/xls", {
		parameters: [{name: "year", bindType: "dynamic", value: 2026}],
	}]]);
});
