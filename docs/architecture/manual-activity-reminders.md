# Manual activity reminders

Consultants can request a single email per selected participant from the program Activities page. This is an explicit action, not a scheduled campaign. It uses the existing SES sender and web base URL from `app.invitations`; WhatsApp is not enabled by this increment.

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
