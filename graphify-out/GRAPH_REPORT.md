# Graph Report - Averyn  (2026-12-17)

## Corpus Check
- 469 files · ~314,701 words
- Verdict: corpus is large enough that graph structure adds value.
- Unclassified: 49 file(s) not represented in the graph (top: (none) 11, .xml 8, .gpx 5)

## Summary
- 4829 nodes · 13186 edges · 320 communities (163 shown, 157 thin omitted)
- Extraction: 94% EXTRACTED · 6% INFERRED · 0% AMBIGUOUS · INFERRED: 845 edges (avg confidence: 0.84)
- Token cost: 0 input · 0 output

## Community Hubs (Navigation)
- Privacy Zone Tests
- Backend Routes and Rate Limits
- Test Assertions
- Social Profile Backend
- Web Account Page
- Web API Client Types
- Mobile History Repository
- Analysis and Data Deletion
- iOS ContentView and Sections
- GPS Quality Report
- Activity Ingest Tests
- Activity Access and Zone Cut
- Android Main Activity and Tabs
- HR Reference Evaluate Tool
- Android Tracking Notifications
- Android Activity Cache
- Recorder State Events and RR
- Progress and Civil Dates
- Web Activity List and Analysis
- Cache IO Utilities
- Sync Status and Read Path
- OIDC Config and Rate Limit
- Backend Test Harness
- Health Connect Export
- iOS BLE and Activity Store
- Activity Ingest
- Social Tests
- Replay and Diagnostics
- iOS Recovery and Clock
- Android App and Social UI
- Social Store and Reports
- Android Feed Screen
- iOS Heart Rate Monitor
- Android BLE Types
- iOS Auth Manager
- Web Dependencies
- ADRs 10-13 Ecosystem Identity Health
- Recorder Tests
- JWT Auth
- Android Export
- Activity Recorder
- Activity State Machine
- BLE HR Adapter
- Web Activity Detail
- Synapse Recording
- Synapse Control
- Synapse Raw Frame Schema
- Activity Analysis Store
- iOS History and Export
- Backend Config
- TDDs 10-12 Records Read Path Zones
- Activity Summary Cache
- iOS History Views
- Synapse Routes Tests
- Synapse Raw Frame Decoder
- iOS Auth Errors and HealthKit
- Web Social Profile
- Analysis Tests
- FIT Parser Tests
- User Profile and Max HR
- Community 60
- Community 61
- Community 62
- Community 63
- Community 64
- Community 65
- Community 66
- Community 67
- Community 68
- Community 69
- Community 70
- Community 71
- Community 72
- Community 73
- Community 74
- Community 75
- Community 76
- Community 77
- Community 78
- Community 79
- Community 80
- Community 81
- Community 82
- Community 83
- Community 84
- Community 85
- Community 86
- Community 87
- Community 88
- Community 89
- Community 90
- Community 91
- Community 92
- Community 93
- Community 94
- Community 95
- Community 96
- Community 97
- Community 98
- Community 99
- Community 100
- Community 101
- Community 102
- Community 103
- Community 104
- Community 105
- Community 106
- Community 107
- Community 108
- Community 109
- Community 110
- Community 111
- Community 112
- Community 113
- Community 114
- Community 115
- Community 116
- Community 117
- Community 118
- Community 119
- Community 120
- Community 121
- Community 122
- Community 123
- Community 124
- Community 125
- Community 126
- Community 127
- Community 128
- Community 129
- Community 130
- Community 131
- Community 132
- Community 133
- Community 134
- Community 135
- Community 136
- Community 137
- Community 138
- Community 139
- Community 140
- Community 141
- Community 142
- Community 143
- Community 144
- Community 145
- Community 146
- Community 147
- Community 148
- Community 149
- Community 150
- Community 151
- Community 152
- Community 153
- Community 154
- Community 155
- Community 156
- Community 157
- Community 158
- Community 159
- Community 160
- Community 161
- Community 162
- Community 163
- Community 164
- Community 165
- Community 166
- Community 167
- Community 168
- Community 169
- Community 170
- Community 171
- Community 172
- Community 173
- Community 174
- Community 176
- Community 177
- Community 178
- Community 179
- Community 180
- Community 181
- Community 182
- Community 183
- Community 184
- Community 185
- Community 186
- Community 187
- Community 188
- Community 189
- Community 190
- Community 191
- Community 192
- Community 193
- Community 194
- Community 195
- Community 196
- Community 197
- Community 198
- Community 199
- Community 200
- Community 201
- Community 202
- Community 205
- Community 206
- Community 207
- Community 209
- Community 210
- Community 211
- Community 212
- Community 214
- Community 215
- Community 216
- Community 229
- Community 257
- Community 258

## God Nodes (most connected - your core abstractions)
1. `ActivityRecorder` - 111 edges
2. `ActivityStore` - 104 edges
3. `LocationSample` - 97 edges
4. `t()` - 74 edges
5. `ApiResult` - 72 edges
6. `Sport` - 67 edges
7. `social()` - 59 edges
8. `activities()` - 54 edges
9. `AverynClient` - 54 edges
10. `HeartRateSample` - 52 edges

## Surprising Connections (you probably didn't know these)
- `Code of Conduct (Contributor Covenant 2.1)` --conceptually_related_to--> `Security`  [EXTRACTED]
  CODE_OF_CONDUCT.md → apps/ios/Averyn/KeychainStore.swift
- `Security` --cites--> `ADR-0013 Health data special category`  [EXTRACTED]
  apps/ios/Averyn/KeychainStore.swift → docs/adr/0013-health-data-special-category.md
- `shared/sensors` --conceptually_related_to--> `Synapse Device SDK Specification (frozen)`  [INFERRED]
  shared/README.md → docs/strategy/04-synapse-device-sdk-spec.md
- `feedHeartRate()` --references--> `HeartRateSample`  [EXTRACTED]
  apps/android/src/main/kotlin/dev/averyn/android/AverynApplication.kt → shared/sensors/src/commonMain/kotlin/dev/averyn/sensors/HeartRateSample.kt
- `feedRrInterval()` --references--> `RrInterval`  [EXTRACTED]
  apps/android/src/main/kotlin/dev/averyn/android/AverynApplication.kt → shared/sensors/src/commonMain/kotlin/dev/averyn/sensors/HeartRateSample.kt

## Import Cycles
- None detected.

## Hyperedges (group relationships)
- **Core stack decisions (KMP, Ktor, Postgres, web)** — docs_adr_0004_kotlin_multiplatform_shared_native_ui, docs_adr_0005_ktor_modular_monolith, docs_adr_0006_postgres_postgis_s3_storage, docs_adr_0007_web_stack [INFERRED 0.85]
- **Raw JSONL as system of record, derived data recomputable** — docs_adr_0015_local_activity_store_jsonl_file, docs_adr_0016_server_raw_activity_storage_raw_jsonl_system_of_record, docs_adr_0023_activity_analysis_storage_derived_tables, docs_adr_0024_personal_records_best_efforts_table, docs_adr_0022_imported_activity_provenance_original_and_canonical [INFERRED 0.85]
- **Health data consent and deletion lifecycle** — docs_adr_0013_health_data_special_category_per_scope_consent, docs_adr_0021_consent_health_data_consents_api, docs_adr_0020_sensor_raw_channels_rr_sidecar, docs_adr_0017_data_deletion_and_retention_tombstone [INFERRED 0.85]
- **Social and community decision chain** — docs_adr_0031_social_and_community, docs_adr_0033_no_federation, docs_adr_0034_social_scope_and_device_openness, docs_adr_0035_no_admin_interface_before_moderation, docs_adr_0036_social_in_the_launch [EXTRACTED 0.95]
- **Activity record, sync, view, analysis pipeline** — docs_design_tdd_0001_tracking_engine, docs_design_tdd_0002_activity_sync, docs_design_tdd_0003_web_activity_view, docs_design_tdd_0009_activity_analysis [INFERRED 0.85]
- **Single visibility check and zone cut for every non-owner surface** — docs_design_tdd_0018_social_graph_activityaccess, docs_design_tdd_0016_privacy_zones_hidingzones, docs_design_tdd_0019_feed, docs_design_tdd_0020_likes_comments [EXTRACTED 0.95]
- **Derived-at-read metrics pattern (zones, records)** — docs_metrics_hr_zones, docs_metrics_activity_analysis, docs_design_tdd_0010_best_efforts_records_not_stored [INFERRED 0.75]
- **Privacy documentation set** — docs_privacy_data_classification, docs_privacy_dpia, docs_privacy_threat_model [EXTRACTED 0.95]
- **Tracking core: pipeline, state machine, GPS quality, sync** — docs_product_reference_report_v0_1_tracking_engine, docs_product_reference_report_v0_1_activity_state_machine, docs_product_reference_report_v0_1_gps_quality, docs_product_reference_report_v0_1_sync_protocol [INFERRED 0.85]
- **Self-host backup, restore, upgrade and incident procedures** — docs_runbooks_backup_database, docs_runbooks_restore_database, docs_runbooks_upgrade_self_hosted, docs_runbooks_incident [EXTRACTED 0.85]
- **Averyn-side Synapse integration components** — docs_strategy_02_averyn_synapse_integration_ble_adapter, docs_strategy_02_averyn_synapse_integration_fit_importer, docs_strategy_02_averyn_synapse_integration_device_manager, docs_strategy_02_averyn_synapse_integration_cloud_client [EXTRACTED 0.85]
- **Frozen Synapse strategy input superseded by review and ADRs** — docs_strategy_04_synapse_device_sdk_spec, docs_strategy_05_master_index, docs_strategy_readme, docs_strategy_review_2026_09_27 [EXTRACTED 0.95]
- **Device campaign: matrix, social session, GPX validation, fixtures** — docs_testing_device_matrix, docs_testing_social_session, docs_testing_device_matrix_gpx_validation, tests_gps_fixtures_readme [INFERRED 0.75]

## Communities (320 total, 157 thin omitted)

### Community 0 - "Privacy Zone Tests"
Cohesion: 0.07
Nodes (16): PrivacyZoneTest, contains(), crosses(), hidingZones(), PrivacyZoneCutTest, PrivacyZone, PrivacyZones, Track (+8 more)

### Community 1 - "Backend Routes and Rate Limits"
Cohesion: 0.07
Nodes (15): errorBody(), owner(), perUserRateLimit(), receiveToFile(), AccountDeletedException, userIdFor(), consent(), ConsentDataDeletion (+7 more)

### Community 2 - "Test Assertions"
Cohesion: 0.07
Nodes (18): UnitSystem, IMPERIAL, METRIC, LocationSample, Sport, HIKE, RIDE, RUN (+10 more)

### Community 3 - "Social Profile Backend"
Cohesion: 0.07
Nodes (7): signed(), SocialProfile, ActivityReader, ApiResult, AverynClient, Fetched, FakeReader

### Community 4 - "Web Account Page"
Cohesion: 0.07
Nodes (48): Account(), download(), grant(), remove(), revoke(), run(), saveProfile(), GRANTABLE_SCOPES (+40 more)

### Community 5 - "Web API Client Types"
Cohesion: 0.07
Nodes (51): ActivityDetails, ActivityPage, AnalysisElevation, AnalysisHeartRate, AnalysisSeries, AnalysisSplit, AnalysisTotals, AnalysisVersions (+43 more)

### Community 6 - "Mobile History Repository"
Cohesion: 0.11
Nodes (8): ActivityPage, DetailSnapshot, ZonesSnapshot, HistoryRepository, toDetailSnapshot(), LocalZonesStore, StoredZones, HistoryRepositoryTest

### Community 7 - "Analysis and Data Deletion"
Cohesion: 0.08
Nodes (18): AnalysisService, UserData, module(), RawObjectStore, synapse(), uuid(), FeatureField, BAND_HRV (+10 more)

### Community 8 - "iOS ContentView and Sections"
Cohesion: 0.09
Nodes (20): AccountSection, .body, BandSection, .body, compatibilityText(), ContentView, .body, .format (+12 more)

### Community 9 - "GPS Quality Report"
Cohesion: 0.08
Nodes (29): bucketFor(), buildQualityReport(), IntervalBucket, FROM_15S_TO_60S, FROM_2S_TO_5S, FROM_5S_TO_15S, OVER_60S, UNDER_2S (+21 more)

### Community 11 - "Activity Access and Zone Cut"
Cohesion: 0.09
Nodes (18): hideZonesIn(), ActivityAccess, Relation, toPublic(), idParam(), io(), newToken(), respondCard() (+10 more)

### Community 12 - "Android Main Activity and Tabs"
Cohesion: 0.08
Nodes (28): AccountSection(), AppTab, FEED, HISTORY, PEOPLE, RECORD, BackgroundLocationDialog(), BandSection() (+20 more)

### Community 13 - "HR Reference Evaluate Tool"
Cohesion: 0.13
Nodes (30): Check, evaluate(), HrReference, hrReference(), Inputs, parseExport(), render(), RowResult (+22 more)

### Community 14 - "Android Tracking Notifications"
Cohesion: 0.07
Nodes (6): cancelGpsLostNotification(), postGpsLostNotification(), postInterruptedNotification(), buildLocationSample(), TrackingService, LocalBinder

### Community 15 - "Android Activity Cache"
Cohesion: 0.14
Nodes (8): ActivityCache, CachedActivityDetail, CachedUnits, CacheIndex, CacheIndexEntry, CacheManifest, CacheStats, ActivityCacheTest

### Community 16 - "Recorder State Events and RR"
Cohesion: 0.16
Nodes (4): StateEvent, RrInterval, ActivityMetadata, ActivityStoreTest

### Community 17 - "Progress and Civil Dates"
Cohesion: 0.11
Nodes (21): activityDays(), CivilDate, civilFromDays(), countsInTotals(), daysSinceEpoch(), floorDiv(), floorMod(), localDay() (+13 more)

### Community 18 - "Web Activity List and Analysis"
Cohesion: 0.14
Nodes (35): ActivityList(), Analysis(), HeartRateZonesTable(), splitRate(), analysis, UPlotConstructor, ChartSeries, elevationSeries() (+27 more)

### Community 19 - "Cache IO Utilities"
Cohesion: 0.07
Nodes (15): createTestDir(), deleteRecursively(), filesUnder(), readBytes(), readText(), createTestDir(), deleteRecursively(), filesUnder() (+7 more)

### Community 20 - "Sync Status and Read Path"
Cohesion: 0.18
Nodes (3): SyncRunResult, SyncStatus, ActivitySyncTest

### Community 21 - "OIDC Config and Rate Limit"
Cohesion: 0.10
Nodes (9): content(), discoveredJwks(), OidcConfig, clientConfig(), legalUrl(), RateLimitTest, AuthTest, ClientConfigTest (+1 more)

### Community 22 - "Backend Test Harness"
Cohesion: 0.19
Nodes (7): auth(), TestIssuer, TestStack, syncPending(), upload(), uploadRrSidecar(), uploadSidecars()

### Community 23 - "Health Connect Export"
Cohesion: 0.10
Nodes (11): HealthConnectAvailability, AVAILABLE, UNAVAILABLE, UPDATE_NEEDED, HealthConnectExporter, HealthConnectExporterTest, WorkoutExport, workoutExport() (+3 more)

### Community 24 - "iOS BLE and Activity Store"
Cohesion: 0.08
Nodes (6): SynapseBand, .consents, .isAvailable, .knownIdentifier, .recordRrIntervals, .supportsRr

### Community 25 - "Activity Ingest"
Cohesion: 0.08
Nodes (16): ActivityCursor, ActivityIngest, Existing, IngestResult, AccountDeleted, Conflict, Created, Existing (+8 more)

### Community 27 - "Replay and Diagnostics"
Cohesion: 0.10
Nodes (28): diagnosticsOf(), onClock(), ReplayResult, RecordLossReason, INVALID_VALUE, TRUNCATED_RECORD, UNKNOWN_RECORD_TYPE, AlgorithmVersions (+20 more)

### Community 28 - "iOS Recovery and Clock"
Cohesion: 0.08
Nodes (9): nowElapsedRealtimeMs(), nowTimeMs(), .controls, CLLocation, LocationTracker, .canRecord, .canRecordInBackground, .permissionLabel (+1 more)

### Community 29 - "Android App and Social UI"
Cohesion: 0.10
Nodes (17): AverynApplication, asUnit(), AvatarImage(), avatarJpeg(), DetailsEditor(), HandleSearch(), PeopleHome(), PeopleScreen() (+9 more)

### Community 30 - "Social Store and Reports"
Cohesion: 0.11
Nodes (16): ReportRecord, SocialExport, ActivityDetails, FeedItem, FeedPage, FollowRequests, PublicActivity, PublicActivityPage (+8 more)

### Community 31 - "Android Feed Screen"
Cohesion: 0.07
Nodes (10): defaultTitle(), FeedList(), FeedScreen(), RouteDrawing(), HealthRationaleActivity, DayPart, AFTERNOON, EVENING (+2 more)

### Community 32 - "iOS Heart Rate Monitor"
Cohesion: 0.08
Nodes (4): HeartRateMonitor, .isAvailable, .supportsRr, HeartRateSource

### Community 33 - "Android BLE Types"
Cohesion: 0.10
Nodes (3): SynapseBleAdapter, BluetoothGattCallback, ScanCallback

### Community 34 - "iOS Auth Manager"
Cohesion: 0.09
Nodes (10): AuthManager, ClientConfig, .compatibility, .mapStyleURL, .normalizedServerURL, .privacyPolicyURL, .serverURL, .termsURL (+2 more)

### Community 35 - "Web Dependencies"
Cohesion: 0.07
Nodes (37): dependencies, maplibre-gl@^6.20.0, oidc-client-ts@^3.5.0, react@^19.3.1, react-dom@^19.3.1, uplot@^1.6.32, devDependencies, oxlint@^1.96.0 (+29 more)

### Community 36 - "ADRs 10-13 Ecosystem Identity Health"
Cohesion: 0.07
Nodes (34): ADR-0010 Ecosystem boundary, ADR-0011 Identity: OIDC relying party, ADR-0012 CLA and App Store distribution, Contributor License Agreement (cla-assistant), ADR-0013 Health data special category, DPIA release gate for managed health processing, Per-scope revocable consent, ADR-0014 Sensor integration contract (+26 more)

### Community 39 - "Android Export"
Cohesion: 0.13
Nodes (5): exportDiagnostics(), exportGpx(), exportRaw(), ExportResult, ActivityStore

### Community 41 - "Activity State Machine"
Cohesion: 0.10
Nodes (18): ActivityState, COMPLETED, FAILED, IDLE, PAUSED, PREPARING, RECORDING, STOPPING (+10 more)

### Community 42 - "BLE HR Adapter"
Cohesion: 0.09
Nodes (5): BleHrAdapter, BluetoothGattCallback, ScanCallback, HrSensor, SensorAdapter

### Community 43 - "Web Activity Detail"
Cohesion: 0.11
Nodes (25): ActivityDetail(), remove(), AnalysisState, Loaded, ActivitySummary, deleteActivity(), getActivity(), getAnalysis() (+17 more)

### Community 44 - "Synapse Recording"
Cohesion: 0.13
Nodes (15): IntList, SynapseRecording, Level, Segment, StreamData, LinkedHashMap, SynapseChannelDto, SynapseFeaturesDto (+7 more)

### Community 45 - "Synapse Control"
Cohesion: 0.15
Nodes (3): SynapseControl, SynapseControlError, SynapseVectorsTest

### Community 46 - "Synapse Raw Frame Schema"
Cohesion: 0.06
Nodes (33): description, dropped_max, flag_bits, link_start, power_is_model, ts_epoch_wrapped, frame_version, header_bytes (+25 more)

### Community 47 - "Activity Analysis Store"
Cohesion: 0.14
Nodes (10): ActivityAnalysisStore, OutdatedActivity, ActivityAnalysis, AnalysisAlgorithmVersions, AnalysisElevation, AnalysisHeartRate, AnalysisHeartRateSeries, AnalysisSeries (+2 more)

### Community 48 - "iOS History and Export"
Cohesion: 0.11
Nodes (4): .body, hardwareIdentifier(), PreparedExport, RecorderViewModel

### Community 49 - "Backend Config"
Cohesion: 0.06
Nodes (32): modules, averyn, client, database, legal, limits, oidc, s3 (+24 more)

### Community 50 - "TDDs 10-12 Records Read Path Zones"
Cohesion: 0.10
Nodes (30): TDD-0010 Best efforts and personal records, TDD-0011 Mobile read path (server on the phone), Copy of the server on the device (cache, ADR-0025), Server-driven merge of the activity list, Local summary (<id>.summary.json), TDD-0012 Profile, HR zones and phone map, trackMapOf and TrackMapView (MapLibre), UserProfile (units, maxHrBpm) (+22 more)

### Community 51 - "Activity Summary Cache"
Cohesion: 0.11
Nodes (21): ActivitySummary, CachedSummaries, HistoryItem, HistorySnapshot, HistorySource, DEVICE, GPX, LOCAL (+13 more)

### Community 52 - "iOS History Views"
Cohesion: 0.15
Nodes (13): ActivityDetailView(), AnalysisView(), DeviceRowView(), formatDate(), HistoryRowView(), HistorySection(), SeriesChart(), syncLabel() (+5 more)

### Community 54 - "Synapse Raw Frame Decoder"
Cohesion: 0.09
Nodes (25): decodeSynapseRawFrame(), SynapseRawFormat, S16, S32, S8, SynapseRawHeader, SynapseRawInvalid, TOO_SHORT (+17 more)

### Community 55 - "iOS Auth Errors and HealthKit"
Cohesion: 0.09
Nodes (16): AuthError, badServerResponse, cancelled, noServer, noToken, HealthKitExporter, Failure, denied (+8 more)

### Community 56 - "Web Social Profile"
Cohesion: 0.15
Nodes (24): deleteAvatar(), getUserByHandle(), putPublicProfile(), Relation, SocialProfile, uploadAvatar(), FindByHandle(), find() (+16 more)

### Community 58 - "FIT Parser Tests"
Cohesion: 0.30
Nodes (3): fitSeconds(), semicircles(), FitParserTest

### Community 59 - "User Profile and Max HR"
Cohesion: 0.16
Nodes (7): MaxHrInput, parseMaxHr(), UserProfile, UserProfileTest, ProfileSnapshot, LocalProfileStore, StoredProfile

### Community 60 - "Community 60"
Cohesion: 0.14
Nodes (15): civilFromDays(), exportGpxToFile(), floorDiv(), floorMod(), GpxContent, ACCEPTED_ONLY, RAW, isoInstant() (+7 more)

### Community 61 - "Community 61"
Cohesion: 0.15
Nodes (23): ACCENT, axisOptions(), Chart(), Prepare, getSynapse(), getSynapseWindow(), SynapseFeatures, SynapseWindow (+15 more)

### Community 62 - "Community 62"
Cohesion: 0.12
Nodes (7): ExportedActivity, ExportedConsentGrant, ExportManifest, ConsentGrant, ConsentStore, privacyZones(), PrivacyZoneStore

### Community 63 - "Community 63"
Cohesion: 0.15
Nodes (13): ImportedHeartRate, ImportedPoint, ImportedTrack, Parsed, TrackCanonicalizer, TrackCanonicalizerTest, ActivityRecord, Event (+5 more)

### Community 65 - "Community 65"
Cohesion: 0.07
Nodes (27): environment, ports, AVERYN_DOMAIN, AVERYN_IDP_ORIGIN, AVERYN_LOCAL_CERTS, AVERYN_OIDC_INTERNAL_URL, IDP_HOST, IDP_ISSUER (+19 more)

### Community 66 - "Community 66"
Cohesion: 0.07
Nodes (27): ACC, device_config, ECG, feature, GYRO, MAG, POWER, PPG (+19 more)

### Community 67 - "Community 67"
Cohesion: 0.12
Nodes (4): ParseResult, Complete, Incomplete, Invalid

### Community 69 - "Community 69"
Cohesion: 0.09
Nodes (23): Android app README, Backend README, ADR-0004 KMP shared logic, native UI and tracking, ADR-0005 Ktor modular monolith, ADR-0006 PostgreSQL/PostGIS and S3 storage, ADR-0029 Upload keeps valid lines, Count unusable lines in dropped_records instead of 422, Architecture overview (+15 more)

### Community 72 - "Community 72"
Cohesion: 0.09
Nodes (23): Synapse track (levels L0, L1, L2, L3, L1R), SYNAPSE x Averyn - Visione Strategica Completa (frozen), Four-phase realistic roadmap, Synapse Band v1 (sport sensors, EUR 249), SYNAPSE-24 Restructure Plan (frozen), Device Software Platform target structure (firmware, sdk), Signed OTA (Ed25519) and per-device X.509 certs, Repo split: synapse-ml, synapse-cloud, synapse-datasets (+15 more)

### Community 73 - "Community 73"
Cohesion: 0.30
Nodes (5): analyzeActivity(), ActivityAnalyzerTest, sample(), totals(), track()

### Community 74 - "Community 74"
Cohesion: 0.09
Nodes (3): fitCamera(), TrackMapView(), TrackMap

### Community 75 - "Community 75"
Cohesion: 0.17
Nodes (5): awaitOrFalse(), GattStepper, synapseNotifyPlan(), GattStepperTest, SynapseConsents

### Community 76 - "Community 76"
Cohesion: 0.19
Nodes (20): ApiError, ArchiveReport, importArchive(), importFile(), ImportKind, ImportResponse, toApiError(), ArchiveResult() (+12 more)

### Community 77 - "Community 77"
Cohesion: 0.14
Nodes (16): assignHeartRateToSplits(), buildElevation(), buildHeartRate(), buildHeartRateSeries(), buildHistogram(), buildSeries(), buildSplits(), Elevation (+8 more)

### Community 78 - "Community 78"
Cohesion: 0.13
Nodes (15): ArchiveEntryResult, ArchiveImporter, Copy, ArchiveTooBig, Done, FileTooBig, ArchiveLimits, ArchiveReport (+7 more)

### Community 79 - "Community 79"
Cohesion: 0.14
Nodes (12): consentScopesAfterRead(), ConsentScopesTest, ClientConfig, ConsentGrant, ApiFailure, ApiFailureKind, BUSY, FORBIDDEN (+4 more)

### Community 81 - "Community 81"
Cohesion: 0.10
Nodes (21): Synapse Device SDK Specification (frozen), BLE GATT reference (standard + Synapse custom service), C/C++ Embedded SDK synapse-cpp-sdk, FIT developer data fields, MQTT topic structure, Provisioning (mTLS CSR) and OTA security (Ed25519), Python SDK synapse-device (CLI + library), Rust SDK synapse-device (+13 more)

### Community 82 - "Community 82"
Cohesion: 0.08
Nodes (24): ZITADEL_DATABASE_POSTGRES_ADMIN_PASSWORD, ZITADEL_DATABASE_POSTGRES_ADMIN_SSL_MODE, ZITADEL_DATABASE_POSTGRES_ADMIN_USERNAME, ZITADEL_DATABASE_POSTGRES_DATABASE, ZITADEL_DATABASE_POSTGRES_HOST, ZITADEL_DATABASE_POSTGRES_PORT, ZITADEL_DATABASE_POSTGRES_USER_PASSWORD, ZITADEL_DATABASE_POSTGRES_USER_SSL_MODE (+16 more)

### Community 83 - "Community 83"
Cohesion: 0.20
Nodes (5): maskSynapseFeatureFrame(), SynapseRecorder, SynapseSidecarSink, SynapseRecorderTest, Sink

### Community 84 - "Community 84"
Cohesion: 0.11
Nodes (6): enqueueSync(), isNetworkMetered(), shouldRetry(), SyncWorker, SyncWorkerTest, create()

### Community 85 - "Community 85"
Cohesion: 0.10
Nodes (4): observability(), redactedPath(), ObservabilityTest, RedactedPathTest

### Community 86 - "Community 86"
Cohesion: 0.09
Nodes (22): prefix, patterns, patterns, update-types, compose-images, docker-images, gradle-minor-patch, npm-minor-patch (+14 more)

### Community 87 - "Community 87"
Cohesion: 0.17
Nodes (4): SyncStatusStore, SynapseSidecarKind, FEATURES, RAW

### Community 88 - "Community 88"
Cohesion: 0.21
Nodes (8): ActivityMetrics, ActivityMetricsTest, CompletedActivity, LiveSnapshot, RecoveryResult, Completed, Resumed, ingestSample()

### Community 89 - "Community 89"
Cohesion: 0.14
Nodes (11): AppAuth, BandPrefs, .rawOnMobile, .useBand, CoreBluetooth, CoreLocation, Foundation, HealthKit (+3 more)

### Community 90 - "Community 90"
Cohesion: 0.16
Nodes (4): ActivityMapSection, .body, TrackMapView, Coordinator

### Community 91 - "Community 91"
Cohesion: 0.24
Nodes (8): fitCrc(), FitParser, Definition, Field, Invalid, RecordData, ImportParseResult, Invalid

### Community 93 - "Community 93"
Cohesion: 0.26
Nodes (6): bestEfforts(), BestEffortsTest, sample(), totals(), track(), trackWithSilence()

### Community 94 - "Community 94"
Cohesion: 0.21
Nodes (8): SynapseRawOutcome, Accepted, Invalid, OutOfOrder, SynapseRawSession, SynapseSequenceEvent, SynapseStreamSummary, SynapsePowerModelFlagTest

### Community 96 - "Community 96"
Cohesion: 0.10
Nodes (20): compilerOptions, allowArbitraryExtensions, allowImportingTsExtensions, erasableSyntaxOnly, jsx, lib, module, moduleDetection (+12 more)

### Community 97 - "Community 97"
Cohesion: 0.20
Nodes (6): HeartRateMetrics, HeartRateSnapshot, HeartRateMetricsTest, buildLocalSummary(), LocalActivitySummary, localSummaryOf()

### Community 98 - "Community 98"
Cohesion: 0.10
Nodes (13): Reference Report v0.1 (frozen input, 2026-09-24), Main risks and mitigations, Roadmap phases 0-6 and MVP-0..4, Roadmap, Device matrix (real-device campaign), Milestones MVP-0, MVP-1, MVP-2, MVP-3, MVP-4, MVP-L launch milestone, Open decisions (gap policy, project name, cloud provider) (+5 more)

### Community 99 - "Community 99"
Cohesion: 0.24
Nodes (14): BestEffort, candidate(), effortRuns(), fastestWindow(), fastestWindowOf(), gapThresholdMs(), isBetter(), maxPlausibleSpeedMps() (+6 more)

### Community 100 - "Community 100"
Cohesion: 0.24
Nodes (7): SynapseSequenceTracker, SynapseSequenceVerdict, InOrder, OutOfOrder, Reconnect, Restart, SynapseSequenceTrackerTest

### Community 101 - "Community 101"
Cohesion: 0.19
Nodes (13): FeedItem, getFeed(), report(), REPORT_REASONS, ReportReason, Feed(), more(), dayPart() (+5 more)

### Community 104 - "Community 104"
Cohesion: 0.13
Nodes (18): Pull request template, iOS app README, SynapseBand.swift (uncompiled band adapter), CHANGELOG, Social slices S1 and S2 (profiles, follows, feed), Synapse band contract 2.4 (link_start), Contributor License Agreement, Code of Conduct (Contributor Covenant 2.1) (+10 more)

### Community 105 - "Community 105"
Cohesion: 0.17
Nodes (13): fraction(), parseSynapseFeatureFrame(), SynapseFeatureFrame, SynapseFrameResult, Frame, Truncated, UnknownVersion, SynapseHealth (+5 more)

### Community 106 - "Community 106"
Cohesion: 0.29
Nodes (4): buildFeatures(), FeatureConsent, maskFeatureSidecar(), SynapseFeaturesTest

### Community 108 - "Community 108"
Cohesion: 0.18
Nodes (13): ADR-0003 Monorepo with Gradle and npm, ADR-0007 Web stack React/TS/Vite, ADR-0028 Consumer launch target, Three moments: recording, summary, history, ADR-0031 Social and community after launch (superseded), ADR-0032 Users' data is never the product, ADR-0033 No federation, one graph per instance, ADR-0034 Social scope additions and device openness (+5 more)

### Community 110 - "Community 110"
Cohesion: 0.12
Nodes (16): compilerOptions, allowImportingTsExtensions, erasableSyntaxOnly, lib, module, moduleDetection, noEmit, noFallthroughCasesInSwitch (+8 more)

### Community 111 - "Community 111"
Cohesion: 0.18
Nodes (5): ActivityAnalyzer, AnalysisInput, env(), main(), connectAndMigrate()

### Community 112 - "Community 112"
Cohesion: 0.30
Nodes (6): withZones(), AnalysisHeartRateHistogram, HeartRateZone, HeartRateZones, heartRateZones(), HeartRateZonesTest

### Community 114 - "Community 114"
Cohesion: 0.14
Nodes (15): GPX validation with xmllint, Shared Kotlin Multiplatform modules, shared/analysis, shared/api, shared/client, shared/domain, shared/ios-umbrella (Shared framework), shared/metrics (+7 more)

### Community 118 - "Community 118"
Cohesion: 0.17
Nodes (5): NetworkCost, .isExpensive, SyncService, BackgroundTasks, Network

### Community 119 - "Community 119"
Cohesion: 0.12
Nodes (16): CFBundleURLSchemes, properties, AverynCommit, BGTaskSchedulerPermittedIdentifiers, CFBundleDevelopmentRegion, CFBundleDisplayName, CFBundleLocalizations, CFBundleShortVersionString (+8 more)

### Community 120 - "Community 120"
Cohesion: 0.17
Nodes (5): GpxParser, Capture, ELEVATION, TIME, MutablePoint

### Community 122 - "Community 122"
Cohesion: 0.34
Nodes (4): FitBuilder, FitField, FitRecordLayout, fitRun()

### Community 123 - "Community 123"
Cohesion: 0.22
Nodes (12): Runbook: back up a self-hosted instance, Runbook: respond to an incident, Confidentiality incident procedure (contain first), Runbook: reports and moderation (no admin console), Runbooks index and template, Runbook: restore from a backup, Repeat deletions after restore, Runbook: upgrade a self-hosted instance (+4 more)

### Community 124 - "Community 124"
Cohesion: 0.34
Nodes (5): encodeSynapseSidecarRecord(), readSynapseSidecar(), SynapseSidecar, SynapseSidecarRecord, SynapseSidecarTest

### Community 125 - "Community 125"
Cohesion: 0.30
Nodes (3): AuthManager, ServerConfig, finish()

### Community 127 - "Community 127"
Cohesion: 0.14
Nodes (3): feedHeartRate(), feedRrInterval(), BandPrefs

### Community 128 - "Community 128"
Cohesion: 0.18
Nodes (14): Web app index.html (Vite entry), Web app README, Self-hosting guide, Tester builds guide, tools/campaign evaluate (device matrix row from diagnostics), TDD-0003 Web Activity View, TDD-0005 Self-Host Hardening, Content-Security-Policy on the web app (+6 more)

### Community 130 - "Community 130"
Cohesion: 0.16
Nodes (11): Metric: RR interval quality (rr-quality-v1), Metric: Synapse series (synapse-series-v1), Data classification, Health (special category) data class, Restricted data class, DPIA for the managed Averyn service (draft v0.1), DPIA risks R1-R14, Threat model (STRIDE, MVP-1 sync) (+3 more)

### Community 131 - "Community 131"
Cohesion: 0.14
Nodes (13): description, label, options, value, body, attributes, id, type (+5 more)

### Community 132 - "Community 132"
Cohesion: 0.42
Nodes (3): SplitCue, SplitCueTracker, SplitCueTrackerTest

### Community 133 - "Community 133"
Cohesion: 0.24
Nodes (8): ImportReport, ImportResult, AccountDeleted, Created, Existing, Invalid, QuotaExceeded, ImportService

### Community 134 - "Community 134"
Cohesion: 0.36
Nodes (6): PersonalRecord, PersonalRecords, PersonalRecordStore, RecordTarget, SportRecords, bestEffortDistancesM()

### Community 135 - "Community 135"
Cohesion: 0.15
Nodes (12): description, label, options, body, attributes, id, type, validations (+4 more)

### Community 136 - "Community 136"
Cohesion: 0.15
Nodes (12): entrypoint, image, user, volumes, name, services, idp-perms, storage (+4 more)

### Community 137 - "Community 137"
Cohesion: 0.15
Nodes (13): depends_on, condition, db, idp, idp-init, idp-perms, storage, condition (+5 more)

### Community 138 - "Community 138"
Cohesion: 0.15
Nodes (13): environment, AVERYN_MAP_STYLE_URL, AVERYN_PRIVACY_POLICY_URL, AVERYN_RATE_LIMIT_PER_MINUTE, AVERYN_S3_ACCESS_KEY, AVERYN_S3_BUCKET, AVERYN_S3_ENDPOINT, AVERYN_S3_SECRET_KEY (+5 more)

### Community 141 - "Community 141"
Cohesion: 0.17
Nodes (7): ClientCompatibility, APP_BELOW_MINIMUM, APP_TOO_OLD, OK, SERVER_TOO_OLD, UNKNOWN, SemanticVersion

### Community 142 - "Community 142"
Cohesion: 0.23
Nodes (10): ADR-0015 Local activity store, Append-only JSON Lines file per activity, ADR-0016 Server raw activity storage, Uploaded JSONL stored byte-for-byte as system of record, ADR-0022 Imported activity provenance, Keep original GPX next to canonical JSONL, ADR-0023 Activity analysis storage, activity_analyses and activity_splits derived tables with bounded JSONB series (+2 more)

### Community 144 - "Community 144"
Cohesion: 0.17
Nodes (12): acc, ecg, gyro, mag, power, ppg, sync, research_service (+4 more)

### Community 145 - "Community 145"
Cohesion: 0.17
Nodes (12): control_point, description, errors, opcodes, set_time_min_epoch_ms, bad_argument, bad_length, bad_opcode (+4 more)

### Community 146 - "Community 146"
Cohesion: 0.17
Nodes (11): ANDROID_HOME, GRADLE_USER_HOME, TESTCONTAINERS_HOST_OVERRIDE, steps, commands, environment, image, name (+3 more)

### Community 147 - "Community 147"
Cohesion: 0.18
Nodes (10): configFiles, Debug, Release, iOS, name, options, bundleIdPrefix, deploymentTarget (+2 more)

### Community 148 - "Community 148"
Cohesion: 0.24
Nodes (5): AnalysisOutcome, Busy, Failed, NotFound, Ready

### Community 150 - "Community 150"
Cohesion: 0.18
Nodes (11): stream_metadata, entry_bytes, entry_fields, streams, units, count, cut, mg (+3 more)

### Community 151 - "Community 151"
Cohesion: 0.20
Nodes (10): dependencies, info, platform, settings, sources, type, package, product (+2 more)

### Community 152 - "Community 152"
Cohesion: 0.20
Nodes (10): condition, backend, AVERYN_IDP_ORIGIN, AVERYN_MAP_ORIGINS, web, depends_on, environment, ports (+2 more)

### Community 153 - "Community 153"
Cohesion: 0.20
Nodes (9): config, default, MD013, MD024, MD033, MD041, MD060, ignores (+1 more)

### Community 154 - "Community 154"
Cohesion: 0.20
Nodes (9): description, $schema, service, status, bytes, fields, version, title (+1 more)

### Community 155 - "Community 155"
Cohesion: 0.20
Nodes (9): extends, rules, info-contact, info-license, oas3-api-servers, oas3-schema, operation-description, operation-operationId (+1 more)

### Community 156 - "Community 156"
Cohesion: 0.31
Nodes (3): iso_time(), lat_for(), write_fixture()

### Community 157 - "Community 157"
Cohesion: 0.22
Nodes (9): Activity state machine (IDLE..FAILED), GPS quality assessment, Import/export (GPX, FIT, TCX), Mobile architecture (KMP shared, native tracking), iOS and Android platform specifics, Sensor source adapters (BLE, HealthKit, Health Connect, Watch, file import), Offline-first idempotent sync protocol, Tracking Engine pipeline (+1 more)

### Community 158 - "Community 158"
Cohesion: 0.25
Nodes (9): build, entrypoint, ports, restart, volumes, context, dockerfile, backend (+1 more)

### Community 159 - "Community 159"
Cohesion: 0.22
Nodes (9): aliases, command, image, networks, ports, restart, volumes, default (+1 more)

### Community 161 - "Community 161"
Cohesion: 0.64
Nodes (6): canRecordInBackground(), deviceInfo(), hasApproximateLocation(), hasPreciseLocation(), isIgnoringBatteryOptimizations(), locationPermissionLabel()

### Community 162 - "Community 162"
Cohesion: 0.36
Nodes (3): backgroundLocationWanted(), optionalPermissionsMissing(), OptionalPermissionsTest

### Community 164 - "Community 164"
Cohesion: 0.25
Nodes (8): AVERYN_COMMIT, CURRENT_PROJECT_VERSION, FRAMEWORK_SEARCH_PATHS, MARKETING_VERSION, OTHER_LDFLAGS, PRODUCT_BUNDLE_IDENTIFIER, SWIFT_VERSION, base

### Community 167 - "Community 167"
Cohesion: 0.25
Nodes (4): ADR-0008 Project codename Averyn, ADR-0009 Observability baseline, ADR-0019 Crash reporting and tester builds, API contract guide (openapi.yaml, versioning, lint)

### Community 168 - "Community 168"
Cohesion: 0.57
Nodes (8): healthcheck, healthcheck, interval, retries, test, timeout, healthcheck, healthcheck

### Community 169 - "Community 169"
Cohesion: 0.25
Nodes (8): environment, image, restart, volumes, POSTGRES_DB, POSTGRES_PASSWORD, POSTGRES_USER, db

### Community 170 - "Community 170"
Cohesion: 0.25
Nodes (8): IDP_ISSUER, IDP_PORT, WEB_ORIGIN, entrypoint, environment, image, volumes, idp-init

### Community 171 - "Community 171"
Cohesion: 0.46
Nodes (6): parseSynapseStatus(), SynapseStatus, SynapseStatusResult, Status, Truncated, UnknownVersion

### Community 172 - "Community 172"
Cohesion: 0.29
Nodes (3): AverynApp, .body, SwiftUI

### Community 173 - "Community 173"
Cohesion: 0.29
Nodes (7): from, url, from, url, packages, AppAuth, MapLibre

### Community 176 - "Community 176"
Cohesion: 0.29
Nodes (7): flags, charging, clock_wrapped, ecg_signal_absent, lead_off, link_start, transmitting

### Community 177 - "Community 177"
Cohesion: 0.29
Nodes (7): SyncState, FAILED_PERMANENT, FAILED_RETRYABLE, LOCAL_ONLY, QUEUED, READY, UPLOADING

### Community 181 - "Community 181"
Cohesion: 0.33
Nodes (5): plugins, rules, react/only-export-components, react/rules-of-hooks, $schema

### Community 182 - "Community 182"
Cohesion: 0.33
Nodes (6): Zitadel bundled IdP, ADR-0018 TLS edge and public issuer, Caddy edge proxy with TLS overlay, AVERYN_OIDC_INTERNAL_URL discovery setting, ADR-0027 Managed cloud baseline, Self-hosted PMTiles basemap via MapLibre

### Community 183 - "Community 183"
Cohesion: 0.33
Nodes (5): blank_issues_enabled, contact_links, about, name, url

### Community 184 - "Community 184"
Cohesion: 0.33
Nodes (6): AnalysisState, COMPUTING, NOT_CACHED, NOT_SYNCED, READY, UNAVAILABLE

### Community 186 - "Community 186"
Cohesion: 0.33
Nodes (6): feature, bytes, fields, rate_hz, rate_max_hz, version

### Community 187 - "Community 187"
Cohesion: 0.33
Nodes (6): sensor_health_bits, ecg, imu, power, ppg, temp

### Community 188 - "Community 188"
Cohesion: 0.33
Nodes (6): sport_types, cycling, generic, running, sleep, swimming

### Community 190 - "Community 190"
Cohesion: 0.40
Nodes (5): entitlements, path, properties, com.apple.developer.healthkit, com.apple.developer.healthkit.access

### Community 191 - "Community 191"
Cohesion: 0.40
Nodes (3): Metric: Speed and pace (speed-v1), Metric: Automatic splits (splits-v1), Metric spec template (eleven fields)

### Community 192 - "Community 192"
Cohesion: 0.40
Nodes (5): volumes, db-data, idp-bootstrap, oidc-config, storage-data

### Community 193 - "Community 193"
Cohesion: 0.80
Nodes (4): admin(), curl(), first(), e2e-token.sh script

### Community 194 - "Community 194"
Cohesion: 0.80
Nodes (4): api(), curl(), first(), idp-init.sh script

### Community 195 - "Community 195"
Cohesion: 0.40
Nodes (5): characteristics, control_point, feature, status, stream_metadata

### Community 196 - "Community 196"
Cohesion: 0.40
Nodes (5): stress_levels, artifact, baseline, stress, unknown

### Community 197 - "Community 197"
Cohesion: 0.40
Nodes (5): v1_frozen, file, note, sha256, status

### Community 198 - "Community 198"
Cohesion: 0.40
Nodes (3): ci-local.sh script, Local CI gate README, Woodpecker pipeline .woodpecker/ci.yml (the gate)

### Community 199 - "Community 199"
Cohesion: 0.50
Nodes (4): ExportKind, DIAGNOSTICS, GPX, RAW

### Community 200 - "Community 200"
Cohesion: 0.50
Nodes (4): postBuildScripts, basedOnDependencyAnalysis, name, script

### Community 201 - "Community 201"
Cohesion: 0.50
Nodes (4): preBuildScripts, basedOnDependencyAnalysis, name, script

### Community 202 - "Community 202"
Cohesion: 0.50
Nodes (4): Backend: Ktor modular monolith, PostgreSQL/PostGIS plus object storage hybrid, Deployment: self-hosted Docker Compose and managed cloud, Proposed monorepo structure

## Knowledge Gaps
- **294 isolated node(s):** `GPX`, `DIAGNOSTICS`, `RAW`, `RECORD`, `FEED` (+289 more)
  These have ≤1 connection - possible missing edges or undocumented components. (Counts symbols only; 1269 node(s) total have ≤1 connection when file, concept and rationale nodes are included.)
- **157 thin communities (<3 nodes) omitted from report** — run `graphify query` to explore isolated nodes.

## Suggested Questions
_Questions this graph is uniquely positioned to answer:_

- **Why does `ClientConfig` connect `iOS Auth Manager` to `Test Assertions`?**
  _High betweenness centrality (0.193) - this node is a cross-community bridge._
- **Are the 57 inferred relationships involving `ActivityRecorder` (e.g. with `RecoveryGapTracker` and `QualityAssessor`) actually correct?**
  _`ActivityRecorder` has 57 INFERRED edges - model-reasoned connections that need verification._
- **What connects `GPX`, `DIAGNOSTICS`, `RAW` to the rest of the system?**
  _294 weakly-connected nodes found - possible documentation gaps or missing edges._
- **Should `Privacy Zone Tests` be split into smaller, more focused modules?**
  _Cohesion score 0.06815968841285297 - nodes in this community are weakly interconnected._
- **Why does `AuthManager` connect `iOS Auth Manager` to `Community 89`, `Community 118`?**
  _High betweenness centrality (0.136) - this node is a cross-community bridge._
- **Should `Backend Routes and Rate Limits` be split into smaller, more focused modules?**
  _Cohesion score 0.0695970695970696 - nodes in this community are weakly interconnected._
- **Why does `AverynApplication` connect `Android App and Social UI` to `Backend Routes and Rate Limits`, `Android BLE Types`, `Social Profile Backend`, `Web Dependencies`, `Test Assertions`, `Mobile History Repository`, `Android Export`, `Activity Recorder`, `BLE HR Adapter`, `Android Main Activity and Tabs`, `Android Tracking Notifications`, `iOS History Views`, `Android Feed Screen`, `Community 125`, `Community 127`?**
  _High betweenness centrality (0.100) - this node is a cross-community bridge._