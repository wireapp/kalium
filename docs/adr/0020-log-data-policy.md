# 20. Log data policy

Date: 2026-11-25. Revised 2026-12-16: hosts, domains and URL paths are logged in clear. Revised 2026-12-23: URLs in the messages of failed API calls are masked. Revised 2026-12-24: storage, MLS, Proteus, E2EI and unknown failure logs show exception classes, and messages only for database, CoreCrypto and Proteus errors.

## Status

Proposed

## Context

No document says what a log may contain, so each case is decided in review. Logs reach logcat, log files that users send to support, and DataDog. Android sends logs to DataDog from its `dev`, `alpha` and `beta` builds. `alpha` and `beta` are the internal builds that Wire staff use. prism's iOS app also sends them from production builds. Today they can hold credentials and full IDs. HTTP failure logs print the exception message, and Ktor messages carry the full URL, query credentials included (kalium#4786).

`ObfuscateUtil` said IDs may be logged in clear "according to the agreed policy", but that policy was never written down. Lint rules, canary tests and reviews need one table to check against.

Kalium writes most logs and owns the shared logger, so the policy lives here. Applications link it and do not copy it.

## Decision

A log line follows the rule for each kind of data it carries.

| Data | Prod logs |
| --- | --- |
| Credentials: tokens, push tokens, guest link `code` and `key`, signatures, passwords, `access_token` | Never. Fully masked (`***` or `{}`), no hint. |
| IDs: user, conversation, client, team | The first 7 characters, then `***` (`9a1d6c0***`). In a qualified ID (`uuid@domain`) only the UUID is hinted. |
| Backend hosts and domains, Wire-owned or customer, also inside paths and qualified IDs | In clear. They name a server, not a person. |
| URL paths | In clear. An ID-shaped segment (UUID, client ID) gets the ID hint. A credential segment, such as the push token in `push/tokens/{token}`, is fully masked. |
| Query values | In clear by default, such as `size`, `page` and `cursor`. Credential keys (tokens, signatures, `access_token`, guest link `code` and `key`, push tokens) are fully masked, with no hint. ID keys and ID-shaped values (`client`, `since` holding a notification ID) get the ID hint. Content (emails, phone numbers, handles) is masked. |
| Exception messages | HTTP failure logs show the exception class only. Logs of a failed API call keep the message and stack trace, with each URL in them reduced to its host and path under the rules above and its whole query masked. The logs and `CoreFailure` text of storage, MLS, Proteus, E2EI and unknown failures show the class of each exception in the cause chain, with stack frames where useful. They show the message only for database, CoreCrypto and Proteus exceptions, which support needs. URLs in that message are masked the same way. The rest of the text can name a table, a column, a database path or an identifier. Backend errors keep their code, label and message. Other exception logs keep the full message for now. |
| Content: message text, file names, file paths, emails, phone numbers, handles | Never, not even a hint. Log a type, size or count instead. |
| Event names, error codes, counts, durations | Allowed. |

```text
before: nginz-https.acme-corp.com/v9/users/acme-corp.com/9a1d6c0e-…?client=5f2b9e7c4d1a
after:  nginz-https.acme-corp.com/v9/users/acme-corp.com/9a1d6c0***?client=5f2b9e7***
```

Rules that apply to every row:

- The table applies to every level, sink, tag, structured attribute and exception. Two exceptions. First, database, CoreCrypto and Proteus exception messages are kept on purpose, with only their URLs masked, because support needs them. They can hold a local database path, a handle or an unmasked ID. Second, for now, logs of failed API calls keep the message with its URLs masked, and logs that print an exception directly keep the full message. Both can hold file paths or other content. A later change brings the second group under the content row and revises this ADR.
- Every build follows the table, including `alpha` and `beta`. They are internal builds on the production backend, and they may log and send to DataDog, but their log content follows the same rules. Kalium does not know the build type. A rule that lets one build type log more needs a revision of this ADR, and credentials stay masked.
- Hints are prefixes of the real value, so they are stable across installs and log lines.
- A value no longer than its hint is fully masked, because the hint would show all of it.
- A path segment or query value is masked only when a rule above covers it. An uncovered one is logged as it is, so a new credential key or content key needs a rule.
- Changes to the policy go through this ADR. Code does not restate the table. It links here.

## Consequences

Reviews, lint rules and canary tests check against one table. Support can still match log lines that belong to the same conversation or device, because IDs keep a short prefix and hosts and domains are in clear.

A short prefix is still real data, and 7 characters narrow an ID a lot. We accept that for support. Hosts and domains in clear name a customer's backend. We accept that too, because they are not secret and they make a log line useful. A keyed hint per install, replacing the prefix, is possible later work. It is not decided here and would revise this ADR.

Retained logs, meaning files already on devices and in support bundles, are not covered. Each application decides how to treat them.

Existing code that logs more than the table allows is a bug against this ADR. For example, the JSON body redactor does not hint IDs yet. The sanitizing code and the tests that enforce the table follow in separate changes.
