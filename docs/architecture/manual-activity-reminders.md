# Manual activity reminders

## Current flow: manual WhatsApp rounds (2026-12-01)

Activities → Recordar pendientes → Nueva ronda de recordatorios → Abrir WhatsApp
for each participant → send manually → check Enviado. Opening a chat never marks
the checklist and the application cannot confirm sending, delivery or reading.
An image, if desired, is attached manually in WhatsApp; the portal has no image
upload/download operation for this feature. No reminder email is sent. Welcome
and initial-access email behavior is unchanged.

- Each round snapshots its eligible participant list and has a separate persistent
  checklist. New rounds do not overwrite earlier rounds. Creation is idempotent
  by command UUID and serialized under the program lock.
- Eligibility is unchanged: active users, memberships and enrollments with work
  currently available in their guided journey, including unlocked closing surveys.
  No individual activity names, deadlines or pending-work breakdown is included
  in the new message or the WhatsApp API response.
- The message is `🔔 {program name} | ¡Continúa tu proceso y sigue avanzando en tu desarrollo, {full name}!`
  followed by the canonical program activities URL. `full_name` takes precedence
  over the invitation's first/last name. The URL uses `app.invitations.web-base-url`.
- Open `https://api.whatsapp.com/send?phone=...&text=...` directly, with UTF-8
  percent encoding. A reproduction against WhatsApp showed that the `wa.me`
  redirect replaces the bell's `%F0%9F%94%94` with `%EF%BF%BD`; bypassing that
  redirect keeps the original emoji in the supplied text. This is still a manual
  click-to-chat link, not an integration with the WhatsApp Business sending API.
- Each round read rechecks eligibility and current contact data; participants who
  no longer qualify remain in the historical checklist with their WhatsApp link
  disabled. Missing/invalid phone numbers stay visible with an explanation.
- Colombian mobile numbers with ten digits beginning with 3 receive 57 when the
  profile country is Colombia. Already-prefixed Colombian mobile numbers are
  accepted. Other numbers require an explicit +country prefix and 7–15 digits.
  Formatting validity does not guarantee that the number has a WhatsApp account.
- Consultants alone create rounds and mark/unmark recipients. Every checkbox
  write appends an immutable actor/time/version event. Idempotency and expected
  versions protect concurrent edits; uncertain results require a refresh rather
  than automatic retry. Writes require an active program. Histories remain readable
  by authorized consultants after closure.
- Previous email records remain separately available as Correos anteriores.
  The former email-send endpoint now rejects requests with REMINDERS_USE_WHATSAPP,
  including requests from cached older screens. The eligibility helper has no
  mail sender dependency or send operation.
- Migration 20261201020000 adds tenant-scoped rounds, recipients and immutable
  events; grants no runtime DELETE permission on them. It extends atomic program
  deletion to count and remove all three tables while preserving other programs.

The authenticated API remains rooted at `/api/v1/organizations/{org}/programs/{program}/activity-reminders`:
GET lists candidates and paginated round summaries; POST `/rounds` creates with
`commandId`; GET `/rounds/{round}` reads a checklist; POST
`/rounds/{round}/participants/{enrollment}` writes `sent`, `version`, `commandId`;
GET `/rounds/{round}/history` and `/email-history` return paginated histories.
No request invokes WhatsApp or SES on the server; only an explicit browser link
opens WhatsApp for the consultant to review and send.

## Historical email implementation (superseded)

The following records the previous implementation for maintenance of its retained
history. It does not describe the current sending flow.

Consultants could request a single email per selected participant from the program Activities page. This was an explicit action, not a scheduled campaign, using the existing SES sender and web base URL from `app.invitations`.

## Scope and eligibility

- Only a current authorized consultant in an ACTIVE program may preview or send.
- Recipients must have ACTIVE enrollment, membership and user records in that program.
- Include visible, individually scheduled activities with status ASSIGNED or CHANGES_REQUESTED. Exclude archived dimensions, sessions and activities, and sessions already completed by that participant.
- Include unanswered session closing surveys once every activity has been submitted and the session closing configuration is complete. Both COMMENT and PENDING closures qualify; opening the link preserves the existing once-only comment acknowledgement.
- Submitted/in-review/completed activities, locked surveys and inactive enrollments are excluded.
- There is no business cooldown. An in-flight lease only prevents overlapping commands from sending the same person duplicate emails simultaneously.

## Product flow

Activities → Recordar pendientes → select people → review personalized previews → Confirmar y enviar correos.

The browser processes recipients sequentially, displays progress and retains a result for each person even if another fails. No email is sent while opening the dialog or selecting people. There is no automatic retry after a network error.

GET `/api/v1/organizations/{org}/programs/{program}/activity-reminders` returns recipients, their current pending entries, a preview fingerprint and the latest delivery attempt. POST the same path followed by `/{enrollment}` accepts a UUID `commandId`, the preview fingerprint, and `confirmed: true`. Each POST handles one recipient, allowing bounded external calls and incremental results.

The server reloads authorization and pending work for every POST. An outdated preview or no-longer-eligible recipient returns SKIPPED without sending. This avoids silently adding new work to a previously approved preview. A new preview and explicit confirmation are required to send updated content.

## Delivery and retries

The claim is committed under the program lock before the external call. Its primary key is organization, program, enrollment and command. Repeating that command returns the recorded result and never calls SES twice. A partial unique index permits only one REQUESTED attempt per enrollment. The network call runs outside the database transaction and has no SDK retries, with a 30-second total timeout. The browser waits for each recipient before starting the next.

- REQUESTED: a durable claim exists; processing or final status is unconfirmed.
- SENT: SES returned a message ID; this does not prove inbox delivery or reading.
- FAILED: sending was unavailable or SES rejected the request.
- UNKNOWN: acceptance could not be established, including transport errors.
- SKIPPED: no message was sent because eligibility or pending work changed.

A process interruption leaves its committed claim in REQUESTED. When a new explicit command arrives after two minutes, old claims become UNKNOWN and no longer prevent the new command. The interrupted command itself is never retried automatically. An uncertain result is shown to the consultant before any fresh request. This is at-most-once dispatch per command, not a claim of exactly-once inbox delivery.

The additive `activity_reminder_deliveries` migration retains actor, request time and result without storing email bodies or credentials. RLS and composite enrollment foreign keys isolate tenant records. Audits contain identifiers and result only. Existing content, responses and invitations are not changed.

## Links and authentication

Messages contain canonical links to `/my-programs/{program}/activities#activity-{activity}` or `#session-closure-{session}`. They grant no access and contain no authentication token. Existing backend authorization remains authoritative. The login return-path allowlist accepts only the exact UUID-based activities route and these fragments, in addition to invitations. Closures scroll and receive focus after loading; activities open their existing details automatically.

## Validation before publication

1. Use a disposable local test program with two active participants and different assigned activities. Include a requested correction and a session ready for its closing survey.
2. As consultant, verify preview content and select just one person. Confirm one email arrives containing only that person's actionable work.
3. Open activity and closing survey links while signed in, and after signing out. After login, return to the selected item.
4. Submit a pending activity after opening the preview. The old preview must be omitted; refreshing must show the updated work.
5. Verify a suspended/withdrawn/completed participant and archived content are absent. A completed closing survey must not appear again.
6. Verify per-person success/failure results and last attempt. A second deliberate send is allowed immediately after the first finishes. A double click or replayed command must not duplicate a message.

Automated tests use disposable PostgreSQL and a mocked mail boundary. No live recipient receives mail during these checks. Deliverability, spam filtering and inbox rendering require the explicit manual validation above.
