/*
Knowage, Open Source Business Intelligence suite
Copyright (C) 2026 Engineering Ingegneria Informatica S.p.A.

Knowage is free software: you can redistribute it and/or modify
it under the terms of the GNU Affero General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

Knowage is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
GNU Affero General Public License for more details.

You should have received a copy of the GNU Affero General Public License
along with this program. If not, see <http://www.gnu.org/licenses/>.
*/
(function() {
	angular.module("cockpitModule").service("cockpitModule_datasetPreview", function($http, $mdDialog, sbiModule_config, sbiModule_translate) {
		this.open = function(dataset, parameters) {
			return $mdDialog.show({
				templateUrl: sbiModule_config.dynamicResourcesEnginePath + "/angular_1.4/cockpit/directives/cockpit-widget/templates/datasetPreviewDialog.html",
				parent: angular.element(document.body),
				clickOutsideToClose: true,
				controller: ["$scope", function($scope) {
					var grid;
					var requestId = 0;
					var closed = false;
					var previewParameters = angular.copy(parameters || []);
					var columns;
					$scope.translate = sbiModule_translate;
					$scope.datasetLabel = dataset.label;
					$scope.start = 0;
					$scope.limit = 15;
					$scope.total = 0;
					$scope.end = 0;

					function showError(response) {
						var data = response.data || {};
						$scope.error = data.errors && data.errors.length ? data.errors[0].message : sbiModule_translate.load("sbi.generic.error");
					}

					$scope.loadPage = function(start) {
						var currentRequest = ++requestId;
						var body = {start: start, limit: $scope.limit, pars: angular.copy(previewParameters)};
						if ($scope.sorting) body.sorting = angular.copy($scope.sorting);
						$scope.loading = true;
						$scope.error = null;
						grid.api.showLoadingOverlay();
						return $http.post(sbiModule_config.externalBasePath + "/restful-services/2.0/datasets/" + encodeURIComponent(dataset.label) + "/preview", body)
							.then(function(response) {
								if (closed || currentRequest !== requestId) return;
								if (response.data.errors) {
									showError(response);
									grid.api.setRowData([]);
									return;
								}
								if (!columns) {
									columns = response.data.metaData.fields.filter(function(field) {
										return field && typeof field === "object";
									}).map(function(field) {
										return {headerName: field.header, field: field.name, tooltipField: field.name};
									});
									grid.api.setColumnDefs(columns);
								}
								$scope.start = start;
								$scope.total = response.data.results;
								$scope.end = Math.min(start + $scope.limit, $scope.total);
								grid.api.setRowData(response.data.rows);
							}, function(response) {
								if (closed || currentRequest !== requestId) return;
								showError(response);
								grid.api.setRowData([]);
							}).finally(function() {
								if (closed || currentRequest !== requestId) return;
								$scope.loading = false;
								grid.api.hideOverlay();
								if ($scope.error || !$scope.total) grid.api.showNoRowsOverlay();
							});
					};

					$scope.initGrid = function(element) {
						grid = {
							defaultColDef: {sortable: true, resizable: true, suppressMovable: true, width: 150},
							suppressMultiSort: true,
							onSortChanged: function() {
								var sort = grid.api.getSortModel()[0];
								var column = sort && columns.filter(function(item) { return item.field === sort.colId; })[0];
								var sorting = column ? {column: column.headerName, order: sort.sort} : null;
								if (angular.equals(sorting, $scope.sorting || null)) return;
								$scope.$evalAsync(function() {
									$scope.sorting = sorting;
									$scope.loadPage(0);
								});
							}
						};
						new agGrid.Grid(element, grid);
						$scope.loadPage(0);
					};

					$scope.exportDataset = function(format) {
						$scope.error = null;
						return $http.post(sbiModule_config.externalBasePath + "/restful-services/2.0/export/dataset/" + dataset.id.dsId + "/" + format, {
							parameters: angular.copy(previewParameters)
						}).then(function(response) {
							if (closed) return;
							if (response.data.errors) showError(response);
							else $scope.message = "The download has started in background. You will find the result file in your download page.";
						}, function(response) {
							if (!closed) showError(response);
						});
					};

					$scope.closePreview = function() { $mdDialog.hide(); };
					$scope.$on("$destroy", function() {
						closed = true;
						if (grid && grid.api) grid.api.destroy();
					});
				}],
				onComplete: function(scope, element) {
					scope.initGrid(element[0].querySelector(".dataset-preview-grid"));
				}
			});
		};
	});
})();
