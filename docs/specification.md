# ColdChain Specification

Tables, features and rules for the six modules, and for the second service phase two adds next to
them. This is the contract: if the code and this
document contradict each other, one of the two is wrong and it gets fixed in the same change.

In the diagrams, `RAW(16)` is the UUID v7 in binary, `TIMESTAMP_TZ` is `TIMESTAMP WITH TIME ZONE` and
`NUMBER "0/1"` is a boolean with a `CHECK`. Every table carries `created_at` and `updated_at`;
`deleted_at` only appears where there is a soft delete, and `lock_version` only on the aggregates that
change state, where two writers would otherwise overwrite each other in silence.

- [How the six fit together](#how-the-six-fit-together)
- [01 · identity](#01--identity)
- [02 · catalog](#02--catalog)
- [03 · shipment](#03--shipment)
- [04 · telemetry](#04--telemetry)
- [05 · compliance](#05--compliance)
- [06 · advisory](#06--advisory)
- [Beyond the monolith: the triage service](#beyond-the-monolith-the-triage-service) — *in progress*
- [Oracle traps the design already respects](#oracle-traps-the-design-already-respects)

---

## How the six fit together

```mermaid
flowchart TB
  subgraph base["identity · every request arrives with a verified organization and resolved scopes"]
  end
  catalog["catalog<br/><small>storage_profile · product · site</small>"]
  shipment["shipment<br/><small>shipment · shipment_line · custody_event<br/>participant · handoff</small>"]
  telemetry["telemetry<br/><small>device · assignment<br/>reading · batch · excursion</small>"]
  compliance["compliance<br/><small>certificate · certificate_finding</small>"]
  advisory["advisory<br/><small>excursion_alert</small>"]

  catalog -- "frozen thresholds" --> shipment
  shipment -- "dispatch" --> telemetry
  telemetry -- "excursion" --> shipment
  shipment -- "custody and thresholds" --> compliance
  telemetry -- "series and excursions" --> compliance
  shipment -- "who may see it" --> advisory
```

The shipment is the center: nothing moves without it. The two arrows that point back — the excursion
and the late reading — are what make the certificate impossible to compute in a single pass.
`advisory` hangs off the side: it depends on `shipment` only to decide who may see an alert, its rows
come from the triage service, and nothing depends on it.

Communication happens through domain events, synchronous and in-process
([ADR-006](adr/ADR-006-modules-and-events.md)):

| Event | Direction | What it triggers |
|---|---|---|
| `ShipmentDispatched` | shipment → anyone | Records that the shipment left, with its device and its frozen thresholds. The monitoring window itself is opened by the dispatch, through `TelemetryApi` and in the same transaction: telemetry cannot listen to shipment, because shipment already depends on it, and a window opened after the commit could miss the first readings. |
| `ExcursionOpened` | telemetry → shipment | The shipment flags an open excursion; the carrier sees it in their listing without querying telemetry. |
| `ExcursionClosed` | telemetry → shipment | Closes the excursion with its final duration. |
| `ShipmentClosed` | shipment → compliance | Delivery or rejection: triggers issuing version 1 of the certificate. |

`ExcursionOpened` and `ExcursionClosed` also leave the monolith as integration events on the Kafka
topic `coldchain.telemetry.excursion.v1`, keyed by shipment and published through an outbox after the
commit ([ADR-009](adr/ADR-009-kafka-for-integration-events.md)). That feed is for consumers outside
the monolith; modules never read it.

---

## 01 · identity

**Who is asking, and with what permission.**

```mermaid
erDiagram
  organization {
    RAW(16) id PK
    VARCHAR2 tax_id UK
    VARCHAR2 legal_name
    VARCHAR2 trade_name
    VARCHAR2 kind "SHIPPER / CARRIER / WAREHOUSE / LAB"
    VARCHAR2 country
    VARCHAR2 status
  }
  app_user {
    RAW(16) id PK
    RAW(16) organization_id FK
    VARCHAR2 email UK "unique by LOWER(email)"
    VARCHAR2 password_hash
    VARCHAR2 full_name
    VARCHAR2 status "INVITED / ACTIVE / SUSPENDED"
    TIMESTAMP_TZ last_login_at
  }
  role {
    RAW(16) id PK
    VARCHAR2 code UK "ORG_ADMIN, DISPATCHER, DRIVER, QA_REVIEWER, VIEWER"
    VARCHAR2 name
    NUMBER is_system "0/1"
  }
  user_role {
    RAW(16) app_user_id PK
    RAW(16) role_id PK
    RAW(16) granted_by FK
    TIMESTAMP_TZ granted_at
  }
  role_scope {
    RAW(16) role_id PK
    VARCHAR2 scope_code PK "catalog in code, not in a table"
  }
  api_client {
    RAW(16) id PK
    RAW(16) organization_id FK
    VARCHAR2 client_id UK
    VARCHAR2 secret_hash
    VARCHAR2 label
    VARCHAR2 status
    TIMESTAMP_TZ last_used_at
  }
  api_client_scope {
    RAW(16) api_client_id PK
    VARCHAR2 scope_code PK
  }
  refresh_token {
    RAW(16) id PK
    RAW(16) organization_id FK
    RAW(16) app_user_id FK
    RAW(16) family_id "the rotation chain"
    VARCHAR2 token_hash UK "SHA-256, never the token"
    TIMESTAMP_TZ issued_at
    TIMESTAMP_TZ expires_at
    TIMESTAMP_TZ used_at "set when rotated; a second use is reuse"
    TIMESTAMP_TZ revoked_at
  }
  audit_entry {
    RAW(16) id PK
    RAW(16) organization_id FK
    VARCHAR2 actor_type "USER / CLIENT / SYSTEM"
    RAW(16) actor_id
    VARCHAR2 action
    VARCHAR2 resource_type
    RAW(16) resource_id
    JSON payload
    TIMESTAMP_TZ occurred_at
  }
  organization ||--o{ app_user : "employs"
  organization ||--o{ api_client : "machine credential"
  organization ||--o{ audit_entry : "records"
  app_user ||--o{ user_role : "has"
  role ||--o{ user_role : "granted through"
  role ||--o{ role_scope : "groups permissions"
  api_client ||--o{ api_client_scope : "narrows"
  app_user ||--o{ refresh_token : "rotates"
```

### Features

- Organization sign-up with its first administrator (bootstrap), and email invitations for everyone
  else.
- Password login, issuing an *access token* and a *refresh token*, with rotation and revocation.
- Machine credentials (`client_credentials`) for the sensor gateways, with scopes narrowed down to
  ingestion.
- One platform credential for `coldchain-triage`, defined by configuration rather than stored, whose
  token names no organization and opens `/internal/**` only
  ([ADR-011](adr/ADR-011-platform-credential-for-service-calls.md)).
- Granting and revoking roles; querying the effective scopes of the authenticated user.
- Automatic audit of every write: who, which resource, when and with what payload.

### Rules

- The scope catalog lives in code as an enum; the database stores only the assignment. A new
  permission is a reviewable code change, not a row somebody inserts in production.
- Every token carries the organization. The tenancy filter is applied once at the edge, not repeated
  by hand in every query.
- A user belongs to exactly one organization. Data from other organizations is seen through
  participation in a shipment ([ADR-003](adr/ADR-003-visibility-by-participation.md)), never through
  membership.
- Email is globally unique and case-insensitive: a unique index over `LOWER(email)`, because in
  Oracle the default comparison very much is case-sensitive.
- A machine credential's scopes are a child table, not a comma-separated string.
- The platform credential's secret is held as an Argon2id hash in the environment, like every client
  secret. Issuing its token is logged, not audited: the audit trail belongs to an organization, and the
  platform belongs to none.
- Refresh tokens are **stored**, because rotation has to detect reuse: presenting a token that was
  already rotated revokes its whole family. Only a SHA-256 of the token is kept, never the token, and
  the fast hash is the right one here — a 256-bit random value has nothing to brute-force, so the
  Argon2id of R9.11 would only make every refresh cost a tenth of a second. `used_at` and `revoked_at`
  are business states and not soft delete (N6.1).

**Out of scope:** federated SSO, two-factor authentication, users in several organizations.

---

## 02 · catalog

**What gets shipped, and under what conditions.**

```mermaid
erDiagram
  organization {
    RAW(16) id PK
  }
  storage_profile {
    RAW(16) id PK
    RAW(16) organization_id FK
    VARCHAR2 code
    VARCHAR2 name
    NUMBER min_celsius "5,2"
    NUMBER max_celsius "5,2"
    NUMBER max_cumulative_excursion_minutes
    NUMBER max_single_excursion_minutes
    NUMBER min_coverage_percent "5,2"
    NUMBER version
    VARCHAR2 status "DRAFT / ACTIVE / RETIRED"
  }
  product {
    RAW(16) id PK
    RAW(16) organization_id FK
    RAW(16) storage_profile_id FK
    VARCHAR2 sku UK
    VARCHAR2 name
    VARCHAR2 presentation
    NUMBER requires_lot "0/1"
    TIMESTAMP_TZ deleted_at
  }
  site {
    RAW(16) id PK
    RAW(16) organization_id FK
    VARCHAR2 code
    VARCHAR2 name
    VARCHAR2 kind "ORIGIN / HUB / DESTINATION"
    VARCHAR2 address_line
    VARCHAR2 city
    NUMBER latitude "9,6"
    NUMBER longitude "9,6"
    VARCHAR2 timezone
  }
  organization ||..o{ storage_profile : "ref by uuid"
  organization ||..o{ product : "ref by uuid"
  organization ||..o{ site : "ref by uuid"
  storage_profile ||--o{ product : "defines thresholds"
```

### Features

- Storage profiles: the range in degrees, the minutes tolerated out of band (cumulative and in a
  single stretch) and the minimum data coverage required.
- Products with their profile, presentation and whether they require a lot.
- Origin, transit and destination sites, with coordinates and a time zone of their own.
- Paginated listings with search; soft delete instead of a real delete.
- Cloning a profile into the next version when its thresholds have to change.

### Rules

- An `ACTIVE` profile already used by a shipment is not edited: it is cloned into version N+1, which is
  born a draft while version N keeps serving. Activating N+1 moves N to `RETIRED` and its products onto
  N+1, and a retired version never comes back ([ADR-004](adr/ADR-004-frozen-thresholds.md)).
- A catalogue row exists only for the organization that owns it. Naming another organization's
  profile, product or site by id finds nothing, whether to read it, change it or point at it.
- `min_celsius < max_celsius`, and the single-stretch tolerance never exceeds the cumulative one.
  Both are `CHECK` constraints on the table, not service-layer validation.
- Code and SKU are unique within the organization and only among the live rows: a function-based
  unique index that leaves the retired ones out.
- The time zone belongs to the site, not to the server: reports are read in the destination's local
  time.

**Out of scope:** bulk import, catalogs shared between organizations.

---

## 03 · shipment

**The shipment, its custody and who gets to see it.**

```mermaid
erDiagram
  shipment {
    RAW(16) id PK
    VARCHAR2 code UK
    RAW(16) organization_id FK
    RAW(16) origin_site_id FK
    RAW(16) destination_site_id FK
    RAW(16) consignee_organization_id FK
    RAW(16) current_custodian_organization_id FK
    VARCHAR2 status "6 states, see state machine"
    TIMESTAMP_TZ planned_departure_at
    TIMESTAMP_TZ planned_arrival_at
    TIMESTAMP_TZ actual_departure_at
    TIMESTAMP_TZ actual_arrival_at
    NUMBER min_celsius "snapshot"
    NUMBER max_celsius "snapshot"
    NUMBER max_cumulative_excursion_minutes "snapshot"
    NUMBER max_single_excursion_minutes "snapshot"
    NUMBER min_coverage_percent "snapshot"
    NUMBER open_excursion "0/1"
  }
  shipment_line {
    RAW(16) id PK
    RAW(16) shipment_id FK
    RAW(16) product_id FK
    VARCHAR2 product_name_snapshot
    VARCHAR2 lot_code
    NUMBER quantity "14,3"
    VARCHAR2 unit
    DATE expiry_date
    RAW(16) storage_profile_id FK
    NUMBER storage_profile_version
  }
  shipment_participant {
    RAW(16) id PK
    RAW(16) shipment_id FK
    RAW(16) organization_id FK
    VARCHAR2 participation "SHIPPER / CARRIER / CONSIGNEE / OBSERVER"
    RAW(16) added_by FK
    TIMESTAMP_TZ revoked_at
  }
  custody_event {
    RAW(16) id PK
    RAW(16) shipment_id FK
    NUMBER sequence_number UK
    VARCHAR2 kind "CREATED, DISPATCHED, HANDOFF, CHECKPOINT, ARRIVED, DELIVERED, REJECTED"
    RAW(16) from_organization_id FK
    RAW(16) to_organization_id FK
    RAW(16) site_id FK
    RAW(16) actor_user_id FK
    TIMESTAMP_TZ occurred_at
    TIMESTAMP_TZ recorded_at
    NUMBER latitude "9,6"
    NUMBER longitude "9,6"
    VARCHAR2 note
    VARCHAR2 previous_hash
    VARCHAR2 hash
  }
  handoff_request {
    RAW(16) id PK
    RAW(16) shipment_id FK
    RAW(16) from_organization_id FK
    RAW(16) to_organization_id FK
    VARCHAR2 otp_hash
    TIMESTAMP_TZ expires_at
    TIMESTAMP_TZ accepted_at
    VARCHAR2 status "PENDING / ACCEPTED / REJECTED / EXPIRED"
  }
  shipment ||--o{ shipment_line : "contains"
  shipment ||--o{ shipment_participant : "who sees it"
  shipment ||--o{ custody_event : "append-only custody log"
  shipment ||--o{ handoff_request : "two-step handoff"
```

### State machine

```mermaid
stateDiagram-v2
  [*] --> DRAFT
  DRAFT --> IN_TRANSIT : dispatch
  DRAFT --> CANCELLED : cancel
  IN_TRANSIT --> IN_TRANSIT : handoff accepted / checkpoint
  IN_TRANSIT --> AT_DESTINATION : record arrival
  AT_DESTINATION --> DELIVERED : accept delivery
  AT_DESTINATION --> REJECTED : reject delivery
  DELIVERED --> [*]
  REJECTED --> [*]
  CANCELLED --> [*]
```

### Features

- Create the shipment as a draft with its lines, origin, destination and consignee; add and revoke
  participants.
- Dispatch: checks there are lines, an assigned device and a consignee, freezes the thresholds and
  emits the first custody event.
- Two-step handoff: whoever hands over opens the request with a single-use code, whoever receives it
  accepts or rejects it. Custody changes only on acceptance.
- Record checkpoints with position, mark arrival, and close with the delivery accepted or rejected.
- A complete, verifiable timeline of the shipment: every event chains the hash of the previous one.
- A paginated listing that returns exactly the shipments the organization takes part in.

### Rules

- Visibility is participation. If your organization is not listed as a participant, the shipment does
  not exist for you ([ADR-003](adr/ADR-003-visibility-by-participation.md)).
- `custody_event` is append-only and hash-chained. A mistake is not fixed by editing the past: a
  compensating event is emitted.
- Thresholds are copied onto the shipment at dispatch. After that, touching the catalog changes
  nothing about what has already left ([ADR-004](adr/ADR-004-frozen-thresholds.md)). With several
  lines, what is frozen is the strictest range that satisfies all of them, and lines that no single
  range satisfies cannot travel together.
- Both ends of the route are sites of the shipper's catalogue, every line is one of its products, and
  the device is one of its own.
- Each transition has an owner. The shipper dispatches and cancels, the organization holding custody
  records the arrival, and the consignee accepts or rejects the delivery. A participant that is none
  of them gets a `403`; an organization that takes no part gets a `404`.
- The consignee is named at creation; participants added later are carriers or observers. The
  shipper, the consignee and the custodian cannot be removed, because the journey cannot close
  without them.
- A handoff is cancelled only by the two organizations at its ends, and one that expired no longer
  stops the custodian from opening the next.
- No transition happens outside the state machine, and the machine lives in the domain — not
  scattered across the controllers.
- `occurred_at` (when it happened) and `recorded_at` (when it was reported) are different fields. A
  driver with no signal syncs two hours late, and that has to stay visible.
- One pending handoff per shipment, guaranteed with a function-based unique index over the `PENDING`
  status. The code expires and is single-use.
- `sequence_number` is unique per shipment and gap-free. The number is reserved inside the event's own
  transaction, not with a global Oracle sequence.

**Out of scope:** route planning, rates and invoicing, qualified electronic signature.

---

## 04 · telemetry

**What the sensor measured, and when it went out of band.**

```mermaid
erDiagram
  shipment {
    RAW(16) id PK
  }
  device {
    RAW(16) id PK
    RAW(16) organization_id FK
    VARCHAR2 serial UK
    VARCHAR2 model
    VARCHAR2 firmware
    DATE calibration_valid_until
    NUMBER sampling_interval_seconds
    VARCHAR2 status "AVAILABLE / ASSIGNED / MAINTENANCE / RETIRED"
  }
  device_assignment {
    RAW(16) id PK
    RAW(16) shipment_id FK
    RAW(16) device_id FK
    TIMESTAMP_TZ attached_at
    TIMESTAMP_TZ detached_at "null = active"
    RAW(16) attached_by FK
  }
  reading_batch {
    RAW(16) id PK
    RAW(16) api_client_id FK
    RAW(16) device_id FK
    VARCHAR2 idempotency_key UK
    TIMESTAMP_TZ received_at
    NUMBER reading_count
    NUMBER accepted_count
    NUMBER rejected_count
    VARCHAR2 status "ACCEPTED / PARTIAL / REPLAYED"
  }
  temperature_reading {
    RAW(16) id PK
    RAW(16) shipment_id FK
    RAW(16) device_id FK
    RAW(16) reading_batch_id FK
    TIMESTAMP_TZ measured_at UK
    NUMBER celsius "5,2"
    NUMBER humidity_pct "5,2"
    NUMBER battery_pct "5,2"
    VARCHAR2 source "DEVICE / MANUAL / BACKFILL"
  }
  excursion {
    RAW(16) id PK
    RAW(16) shipment_id FK
    VARCHAR2 kind "ABOVE_MAX / BELOW_MIN"
    TIMESTAMP_TZ started_at
    TIMESTAMP_TZ ended_at
    NUMBER duration_seconds
    NUMBER peak_celsius "5,2"
    NUMBER threshold_celsius "5,2"
    RAW(16) opened_by_reading_id FK
    RAW(16) closed_by_reading_id FK
    VARCHAR2 status "OPEN / CLOSED"
  }
  shipment ||..o{ device_assignment : "ref by uuid"
  device ||--o{ device_assignment : "one active at a time"
  device ||--o{ temperature_reading : "measures"
  reading_batch ||--o{ temperature_reading : "idempotent ingestion"
  temperature_reading ||..o{ excursion : "opens and closes"
```

### Features

- Device inventory with its calibration and its declared sampling interval.
- Dispatching a shipment attaches its device, with the thresholds the shipment froze; delivering or
  rejecting it closes the window. The device's owner can also detach it before then. Each window stays
  on record.
- Batch ingestion with an idempotency key: it accepts out-of-order readings, resends and late
  recoveries, and answers how many it accepted, how many it discarded and why.
- Excursion detection when each batch is closed, with the opening and the closing traced to the exact
  reading that caused them.
- The time series of a shipment with its excursions, the same for every organization that takes part
  in it, whoever's gateway sent the readings. Aggregation per minute or per hour, for the chart of a
  long shipment, is not built yet.

### Rules

- A reading belongs to the shipment that had that device assigned at its `measured_at`, **not to the
  current shipment**. It is resolved by assignment window, and a reading outside every window is
  discarded with a reason.
- Resending the same batch duplicates nothing: the idempotency key replies with the original result,
  and the pair `device_id + measured_at` is unique.
- A device cannot have two active assignments. Oracle has no partial indexes, so the exclusion is
  done with a function-based unique index — `CASE WHEN detached_at IS NULL THEN device_id END` —
  taking advantage of `NULL`s not being indexed. It is not a check in Java.
- An excursion opens with the first reading out of band and closes with the first one back inside.
  While it is open, its duration is provisional.
- Ingestion is authorized by a machine credential with the ingestion scope and nothing else. A
  compromised gateway cannot read shipments.
- `temperature_reading` is the only table that grows without a ceiling, and it is **not** partitioned:
  Oracle will not partition on a `TIMESTAMP WITH TIME ZONE` column, and the instant keeps its zone
  (R6.16). Sample uniqueness is a function-based index on `SYS_EXTRACT_UTC(measured_at)`.
- A device belongs to one organization. Only that organization can dispatch a shipment with it, send
  its readings or detach it, and an idempotency key is unique within the organization that sent it.
- The batch goes in as a single batch operation, with the UUIDs generated in the application so there
  is no round trip per row.

**Out of scope:** real device protocols (MQTT, LoRa), geofences, push alerts.

---

## 05 · compliance

**The verdict, and why.**

```mermaid
erDiagram
  shipment {
    RAW(16) id PK
  }
  certificate {
    RAW(16) id PK
    RAW(16) shipment_id FK
    NUMBER version UK
    VARCHAR2 verdict "PASS / PASS_WITH_DEVIATION / FAIL"
    TIMESTAMP_TZ issued_at
    RAW(16) issued_by FK
    TIMESTAMP_TZ evaluated_from
    TIMESTAMP_TZ evaluated_to
    NUMBER reading_count
    NUMBER expected_reading_count
    NUMBER coverage_percent "5,2"
    NUMBER cumulative_excursion_seconds
    NUMBER longest_excursion_seconds
    NUMBER peak_celsius "5,2"
    NUMBER lowest_celsius "5,2"
    JSON threshold_snapshot
    VARCHAR2 document_uri
    VARCHAR2 content_hash
    RAW(16) reviewed_by FK
    TIMESTAMP_TZ reviewed_at
    TIMESTAMP_TZ superseded_at "null = current version"
  }
  certificate_finding {
    RAW(16) id PK
    RAW(16) certificate_id FK
    VARCHAR2 code "EXCURSION_ABOVE_MAX, EXCURSION_BELOW_MIN, DATA_GAP, CALIBRATION_EXPIRED, MISSING_HANDOFF_ACCEPTANCE, NO_DEVICE_ASSIGNED"
    VARCHAR2 severity "INFO / WARNING / CRITICAL"
    RAW(16) excursion_id FK
    JSON detail
    TIMESTAMP_TZ occurred_at
  }
  shipment ||..o{ certificate : "ref by uuid"
  certificate ||--o{ certificate_finding : "backs the verdict"
```

### How the verdict is decided

Two independent things sink a shipment: **the cumulative time out of band** and **the time with
nothing measured**. A gap in the series produces no excursion at all — nobody measured anything — and
that is exactly why the coverage rule is needed.

| Verdict | When |
|---|---|
| `PASS` | Coverage above the minimum and no excursions. |
| `PASS_WITH_DEVIATION` | Coverage good enough and excursions within tolerance, or calibration expired mid-trip. |
| `FAIL` | Excursion beyond tolerance (cumulative or in a single stretch), or coverage below the minimum. |

### Features

- Automatic certificate issuing when the shipment closes, with the numeric summary and the list of
  findings that back it.
- Versioned re-issue when late readings arrive: the previous version is not deleted, it is superseded
  and still readable.
- Manual review by a quality role, recorded without being able to change the computed verdict.
- Download of the certificate as PDF and of the full series as CSV, both with the content hash.
- A dashboard with compliance rate, excursions per carrier, average coverage and average time in
  transit.

### Rules

- The certificate is immutable. New data produces version N+1; there is never an `UPDATE` on one
  already issued ([ADR-005](adr/ADR-005-immutable-certificate.md)).
- The verdict is computed from the shipment's `threshold_snapshot`, never by reading the current
  profile from the catalog.
- Without the minimum coverage there is no `PASS`, even with not a single excursion: **not measuring
  is not complying**. The result is `FAIL` with a `DATA_GAP` finding.
- A calibration that expired mid-trip degrades the verdict to `PASS_WITH_DEVIATION` at best: the
  measurement exists but it is not defensible.
- Every finding points at the fact that produced it. A verdict without traceable findings is not
  issued.
- Coverage is computed against the **expected** readings for the device's sampling interval, not
  against the ones received, and only the readings inside the evaluated window count.
- An excursion still open when the shipment closes counts every minute measured so far towards the
  cumulative total: a shipment delivered out of band does not pass for having stopped measuring.
- Every organization taking part in the shipment is judged against the same series, so a certificate
  re-issued by the consignee says what the one issued by the shipper said. The certificate belongs to
  the shipper's organization, whoever asked for it.
- Only one current version per shipment: a function-based unique index that leaves the superseded
  ones out, and the pair `shipment_id + version` unique as well.

**Out of scope:** PKI signing, per-customer certificate templates, legal archiving.

---

## 06 · advisory

> [Plan 06](plan-06-advisory.md), [ADR-012](adr/ADR-012-triage-is-advice-not-evidence.md).

**Advice about an excursion, kept where the verdict cannot reach it.**

```mermaid
erDiagram
  excursion {
    RAW(16) id PK
  }
  shipment {
    RAW(16) id PK
  }
  excursion_alert {
    RAW(16) id PK
    RAW(16) organization_id FK "whose excursion it is"
    RAW(16) excursion_id UK
    RAW(16) shipment_id
    VARCHAR2 probable_cause "HANDLING_DURING_HANDOFF / REFRIGERATION_FAILURE / DOOR_OPENING / SENSOR_FAULT / UNKNOWN"
    VARCHAR2 severity "LOW / MEDIUM / HIGH"
    NUMBER confidence "3,2 — between 0 and 1, null when source = RULES"
    VARCHAR2 summary_en
    VARCHAR2 summary_es
    VARCHAR2 summary_pt
    VARCHAR2 recommended_action
    VARCHAR2 source "LLM / RULES"
    VARCHAR2 model "null when source = RULES"
    NUMBER context_available "0/1"
    TIMESTAMP_TZ triaged_at
    NUMBER lock_version
  }
  excursion ||..o| excursion_alert : "ref by uuid"
  shipment ||..o{ excursion_alert : "ref by uuid"
```

The rows are not written by any request. They arrive from `coldchain-triage` on the Kafka topic
`coldchain.triage.alert.v1`, and the module only stores and serves them. The listener that reads them
is a delivery channel, `delivery/messaging/advisory`, the way a controller is one for HTTP; the audit
columns of a row it writes name the system actor.

### Features

- Consuming the triage of every excursion, with the newest triage replacing an older one.
- `GET /v1/shipments/{shipmentId}/alerts` for the participants of the shipment, with the summary in the
  caller's language.

### Rules

- **The verdict never reads advice.** `compliance` does not list `advisory` among its allowed
  dependencies, and the build fails if it ever imports it
  ([ADR-012](adr/ADR-012-triage-is-advice-not-evidence.md)).
- Visibility is participation, decided by `shipment`: an outsider asking for the alerts of a shipment
  gets `404` ([ADR-003](adr/ADR-003-visibility-by-participation.md)).
- One alert per excursion. A triage only replaces the stored one when its `triaged_at` is later, so a
  redelivered older message changes nothing.
- A cause is never served without its `confidence` and its `source`.
- The three summaries are stored; the response carries the one that matches `Accept-Language`, with
  English as the fallback.
- A message that can never become an alert goes to `coldchain.advisory.alert-dlt.v1` without a retry,
  and the next one is still consumed.

**Out of scope:** notifying participants by email or webhook, acknowledging or dismissing an alert,
confirming the real cause after the fact.

---

## Beyond the monolith: the triage service

> *In progress* — [plan 07](plan-07-triage-service.md), [ADR-010](adr/ADR-010-second-service-for-excursion-triage.md),
> [ADR-011](adr/ADR-011-platform-credential-for-service-calls.md). The service consumes the feed, asks
> the API for the context and the model for the cause, and publishes the alert the API shows; what is
> left is the evaluation of the model.

`coldchain-triage` is a separate service with its own PostgreSQL. It is not a module: nothing in the
monolith imports it, and it imports nothing from the monolith. What the two share is the topics below
and one internal endpoint.

| Topic | Producer → consumer | Key | What travels |
|---|---|---|---|
| `coldchain.telemetry.excursion.v1` | API (`telemetry`) → triage | `shipmentId` | `ExcursionOpened`, `ExcursionClosed` ([ADR-009](adr/ADR-009-kafka-for-integration-events.md)) |
| `coldchain.triage.alert.v1` | triage → API (`advisory`) | `shipmentId` | `AlertTriaged`: cause, severity, confidence, the three summaries, source, model |
| `coldchain.triage.excursion-dlt.v1` | triage → nobody | `shipmentId` | Feed messages triage can never process |
| `coldchain.advisory.alert-dlt.v1` | API → nobody | `shipmentId` | Alert messages the API can never process |

The internal endpoint is
`GET /api/internal/v1/shipments/{shipmentId}/excursions/{excursionId}/context`, served by `shipment`.

- It returns the excursion, the readings from thirty minutes before it opened to thirty minutes after
  it closed, the frozen thresholds, the participation of the custody holder when it opened, the
  minutes since the last accepted handoff, and the handoffs inside that window.
- It accepts only the platform token, and the platform token is accepted nowhere else
  ([ADR-011](adr/ADR-011-platform-credential-for-service-calls.md)).
- It is left out of the published OpenAPI document and out of the cluster's public route.

Triage owns three tables in its own database:

- `inbox_event` — every feed event received, keyed by `eventId`;
- `excursion_alert` — its working copy of each alert, with the provenance of the triage;
- `event_publication` — its outbox.

The API never reads them.

### Rules

- Delivery is at-least-once in both directions. Triage deduplicates by `eventId`; `advisory` keeps the
  newest triage per excursion.
- An alert always goes out. Without the API, triage classifies without context; without the model, it
  falls back to rules. `source` and `context_available` say which.
- The model receives measurements, the frozen thresholds and the participation of the custody holder,
  never a name, an email or an identifier.
- Nothing is written to Kafka inside a database transaction, on either side: both services publish
  through an outbox.

---

## Oracle traps the design already respects

| Trap | How it is handled |
|---|---|
| **No partial indexes** | Conditional uniqueness with a function-based index: `CASE WHEN cond THEN col END`. Oracle does not index `NULL`s, so the rows that fail the condition drop out of the index on their own. It is the piece behind "one active assignment per device", "one pending handoff per shipment" and "one current certificate version". |
| **Booleans** | `NUMBER(1)` with `CHECK (col IN (0,1))`, mapped to `boolean` by Hibernate. The native 23ai `BOOLEAN` still springs surprises on indexes and drivers. |
| **Empty string is `NULL`** | `''` and `NULL` are the same thing. Required fields are defended with `NOT NULL` plus `CHECK (TRIM(col) IS NOT NULL)`, not by comparing against an empty string. |
| **`JSON` and `CLOB` in queries** | They cannot appear in `DISTINCT`, `GROUP BY` or an equality predicate: ORA-22848 shows up at runtime, not at compile time. `payload`, `detail` and `threshold_snapshot` are only read by key. |
| **`TRUNC` loses precision** | `TRUNC(measured_at,'MI')` turns the `TIMESTAMP` into a `DATE` and takes the fractional seconds with it. A *downsampling* grouping, when it is built, has to do the `CAST` explicitly. |
| **The table that grows** | `temperature_reading`, unpartitioned: Oracle refuses to partition on a `TIMESTAMP WITH TIME ZONE` column (ORA-02329, ORA-03001), and the zone wins (R6.16). |
| **Oracle Free ceiling** | 12 GB of user data and 2 GB of RAM. The demo's series generator works inside that ceiling on purpose. |
| **Test startup** | Testcontainers with `gvenzl/oracle-free:23-slim-faststart`, pinned by digest, and the container reused across classes. A real Oracle, not H2 pretending to be Oracle — which is exactly where these traps would hide until production. |
