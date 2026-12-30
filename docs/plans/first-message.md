# From first launch to first message

Proposed Columba implementation plan · 2026-12-30

A new user should be able to choose how to connect, exchange an address and send a message to someone they know. The user should know whether that person received it, whether Columba is waiting, and what they can do next. Offline retrieval is a separate service that should recover without blocking direct messaging.

## Baseline and boundaries

Reviewed the local `origin/main` snapshot at `2e762eaff`. The working checkout at `631e63920` predates these changes. Base implementation on a revision containing them.

- [PR #1644](https://github.com/torlando-tech/columba/pull/1644) added the bottom-right + action for Text, New message, QR entry, local matching and network lookup. Keep the existing destination and callback. Voice keeps New call.
- [PR #1647](https://github.com/torlando-tech/columba/pull/1647) added reachability guidance. Extend the existing [peer search engine](https://github.com/torlando-tech/columba/blob/2e762eaff/app/src/main/java/network/columba/app/viewmodel/PeerSearchEngine.kt) and screen. Preserve the call variant and existing accessible labels.
- [OnboardingViewModel](../../app/src/main/java/network/columba/app/viewmodel/OnboardingViewModel.kt) currently creates interfaces on completion. Local Wi-Fi starts selected. Internet setup chooses the first community server. A saved preference or running service does not establish peer reachability.
- [PropagationNodeManager](../../app/src/main/java/network/columba/app/service/PropagationNodeManager.kt) selects the lowest-hop eligible candidate and can retain it across startups. Automatic selection without preferred rows bypasses preferred-node failure recording. A periodic selection can return before checking the new relay. [SettingsRepository](../../app/src/main/java/network/columba/app/repository/SettingsRepository.kt) defaults retrieval to one hour. These are plausible failure paths, pending reproduction on devices.
- Work in Columba. Verify sync behavior against the pinned Python LXMF backend. Preserve shared contracts and existing native behavior. No Reticulum or LXMF changes, runtime patches, log scraping, unsolicited test messages or new analytics. Use existing status providers and the [statistics cleanup](python-statistics.md) when available. Link to the [network visualizer](network-visualizer.md) only once that destination exists. Neither project blocks this one.

## Screen references

All images contain simulated data. The screenshots show individual states, including alternatives. A check result appears automatically in production. Demo controls for advancing a scenario are not production actions. Reuse Material 3 tokens, the selected app theme, localized strings and configured navigation.

| [Welcome and identity](first-message/welcome.png) | [Choose connections](first-message/choose.png) | [Internet available](first-message/verify.png) |
| --- | --- | --- |
| ![Choose a name or restore](first-message/welcome.png) | ![Local Wi-Fi selected and internet optional](first-message/choose.png) | ![Server connected while the relay check continues](first-message/verify.png) |

| [Local only](first-message/local.png) | [Community server failure](first-message/failed.png) | [Network status](first-message/status.png) |
| --- | --- | --- |
| ![Listening with no local peers yet](first-message/local.png) | ![Choose another server or continue offline](first-message/failed.png) | ![Connection and offline retrieval status](first-message/status.png) |

| [First Chats screen](first-message/chats.png) | [New message](first-message/new.png) | [No match yet](first-message/lookup.png) |
| --- | --- | --- |
| ![Address exchange and the extended existing FAB](first-message/chats.png) | ![Search with QR and contact options](first-message/new.png) | ![Retry with network context and preserved input](first-message/lookup.png) |

| [Finding a relay](first-message/relay.png) | [Successful empty sync](first-message/working.png) | [No usable candidate](first-message/unavailable.png) |
| --- | --- | --- |
| ![A second relay is being checked](first-message/relay.png) | ![A verified check returned no new messages](first-message/working.png) | ![Direct messaging remains possible](first-message/unavailable.png) |

| [Waiting for a route](first-message/waiting.png) | [First delivery](first-message/sent.png) | [Reply privacy](first-message/notify.png) |
| --- | --- | --- |
| ![An unsent draft survives route discovery](first-message/waiting.png) | ![Delivered message and dismissible follow-up actions](first-message/sent.png) | ![Choose notification visibility](first-message/notify.png) |

Additional handoffs include [sharing an address](first-message/share.png), [confirming a peer](first-message/found.png), [composing](first-message/draft.png), [relay management](first-message/manage.png), [battery settings](first-message/battery.png) and [identity backup](first-message/backup.png).

## 1. Recover automatically from a relay that never syncs · P0

Ship this independently for new and existing installations. Start with a deterministic reproduction. Supply a nearby compatible node A that cannot establish a link and a farther node B that completes with zero messages. With default settings and an empty preferred list, prove the app reaches B without waiting an hour. Include an existing assignment to A after a restart.

### Establish who owns the relay

- [ ] Separate automatic selection, explicit manual selection, ordered preferred nodes, and disabled retrieval. Reuse current preferences, eligibility checks, identity scoping, network restrictions and existing preferred failover. Never populate the user's priority list from automatic discovery. Never override a manual assignment on failure. Show a recovery action instead.
- [ ] Distinguish candidate, applied to the running router, and verified by retrieval. A successful `setOutboundPropagationNode` confirms configuration only. Avoid creating permanent contacts for every failed candidate. Preserve existing contact and outbound relay relationships during migration.
- [ ] Store bounded local health records per identity and node with last attempt, last confirmed success, consecutive failures, normalized reason and retry time. Keep last verified relay distinct from current attempt. Migrate existing auto assignments as unverified unless there is trustworthy per-node evidence. Never attribute the existing global last-sync timestamp to a new node.
- [ ] On a usable network, reconsider an unverified or failing automatic assignment at startup, when a suitable announce first arrives and when a cooldown expires. Coalesce bursts. Preserve a working relay until evidence warrants a change. Rank eligible candidates by recent verified success, failure history, announcement freshness, known usable path, then known hop count. Unknown hop count must not outrank a known short route. Use a deterministic tie break.

### Make the first check immediate and trustworthy

- [ ] With auto-retrieve enabled, run one real retrieval as soon as the selected node is applied and the service is ready. Respect disabled auto-retrieve. An explicit Check now can request one check without enabling the schedule. The normal interval resumes after the initial bounded attempt sequence.
- [ ] Serialize manual, periodic, startup and retry triggers. Associate each attempt with identity, service generation, relay hash and attempt ID. Wait for the matching router update before requesting messages. Recheck ownership before committing. Reject late completions and replayed states. Stop or reconcile the prior transfer before switching. If attribution is ambiguous, show unconfirmed status.
- [ ] Audit `observePropagationStateChanges`, `handlePollResult`, immediate results, watchdog and exceptions together. In [PythonRnsLxmf](../../rns-backend-py/src/main/kotlin/network/columba/app/rns/backend/py/PythonRnsLxmf.kt), absent results can become zero and several failures share the name failed. Preserve raw numeric failure information, result presence and current-attempt evidence through IPC. A fresh completed retrieval with zero messages verifies health. Bare idle, a cached result, cancellation or a reset does not. Only one terminal path may update health and timestamps.
- [ ] Keep retrieval retries separate from message delivery. No automatic resend caused by changing the retrieval relay. Preserve existing send deduplication and in-flight ownership. A successful retrieval on B says nothing about messages still held by A. Keep previously useful relays available for explicit checks and explain that switching does not move queued messages.

| Observation | Action |
| --- | --- |
| Confirmed completion, including zero new messages | Record success for this node, clear its failure streak, show last check and schedule normal retrieval. |
| No path or failed link while the local connection is usable | Cool down this candidate and advance automatic selection. |
| Access denied | Exclude for this identity until policy changes or an explicit retry. Explain why. |
| Timeout, missing identity, transfer error or ambiguous idle | Preserve distinct reasons. Allow bounded retry. Repeated failures can move an automatic candidate aside. Do not report success or assume every error means no route. |
| Service stopped, lost connectivity, changed identity or restricted network | Cancel or suspend without penalizing the node. Re-evaluate only when allowed. |
| No candidate or all cooling down | Show waiting or unavailable. Wake on a new eligible announce, network recovery or earliest permitted retry. |

Start with at most three distinct candidates per recovery cycle and one active transfer. Reuse established cooldowns and transfer deadlines where appropriate. Bound the entire cycle, apply backoff and jitter, and avoid expensive retries on constrained links. Verify these proposed limits with radio and TCP fixtures. No fan-out probes. Reuse [PropagationFailureReason](../../app/src/main/java/network/columba/app/service/PropagationFailureReason.kt) with backend-aware normalization. Do not classify Python access denial as a generic unreachable node simply because the name is failed.

## 2. Verify the chosen connection · P0

- [ ] Keep restore and identity unlock intact. Let new users accept a display name or choose one. Explain who can see the name. Separate saved setup from live connectivity, first outbound message, confirmed delivery and verified retrieval. Resume interrupted setup idempotently. Never replay first run after a user deletes all chats.
- [ ] In `OnboardingPagerScreen` and `OnboardingViewModel`, configure before showing the results. Reuse the existing service readiness and restart flow. Do not create duplicate rows, restart twice, disable imported interfaces or change shared-owner settings. Provide a timeout, retry, edit and continue-offline path. A warning must remain visible after a partial save.
- [ ] Keep Local Wi-Fi initially selected. Internet is opt-in. For community TCP, disclose the chosen endpoint and fallback behavior. Offer the next distinct suitable community server after a failed attempt. Automatic fallback requires explicit consent to the server pool. Stop after a small bounded set, persist the working choice and remove abandoned temporary attempts. Honor network restrictions, bootstrap behavior and custom endpoints. Never attach a public server for a local-only, manual or radio-only choice.
- [ ] Local Wi-Fi can be listening with no peers. Offer a shared-network check and an announce action. Bluetooth requests permission only when selected. Denial leaves other choices intact. RNode and private infrastructure open their existing setup flows and return to verification. Distinguish hardware connected from a reachable peer. If the app is a shared client, identify the owner and explain read-only configuration.
- [ ] Drive status from existing live observations. Show service readiness, each selected interface, peer activity when observed and optional offline retrieval independently. Neither an incoming announce nor a successful relay check gates entry to Chats. Never imply that one connection reaches every destination.

## 3. Make Chats the next step · P1

- [ ] In `ChatsScreen`, show the first-chat panel only for the active identity's first-use Text state after loading. Preserve search, empty search results, archives, existing conversations and Voice. Reuse the existing + FAB. Extend it with **New message** while space permits on first use, then collapse it. Preserve the existing QR, search and sync actions, using overflow for secondary actions if needed.
- [ ] Route scan to the existing QR scanner, enter address to New message, share to the active identity's public address sheet and Explore to Contacts → Network. Keep the QR and share actions available offline. Never include an identity backup in an address share.
- [ ] Add a compact, labeled network indicator to Chats, then other suitable app bars without displacing screen-specific actions. Tap opens Network Status with per-interface connection state, recent activity when available and a separate Offline messages row. Link to existing Manage Interfaces, diagnostics, and eventually the visualizer. Back returns to the caller with draft, input and scroll position intact. No new bottom navigation destination.
- [ ] Reuse `SyncStatusBottomSheet` and `PropagationNodesScreen` for persistent status and advanced controls. Show last successful check for this relay, last attempted check, next scheduled check if known, and a plain-language explanation. Check now joins an existing retrieval. Show Manage relays even while idle. Reserve technical terms for details. Keep manual, preferred, automatic, disabled and no-candidate states distinguishable.

## 4. Guide address exchange and delivery · P1

- [ ] Extend the merged New message destination. Preserve existing name, identity hash and LXMF destination resolution. Provide QR, saved contacts and address sharing from the idle state. Keep network search explicit for a valid address. Retain #1647's connected-interface details. Distinguish invalid input, no local match, lookup in progress, unavailable network, timed-out search and no result. Explain that both people need a shared reachable network. Discard stale results if the query or identity changes.
- [ ] Show name and full selectable address for confirmation. Do not assume a display name proves identity. Do not invent a public key or send to an unresolved recipient. Preserve pending text through route discovery, lifecycle changes and navigation. Key drafts by identity and recipient. Respect app lock and existing draft storage policy.
- [ ] Separate unsent draft, waiting for identity, requesting a route, queued, sent to relay, delivered and failed. Render only states supported by actual delivery evidence. A relay receipt is not recipient delivery. Give a next action on failure and protect against duplicate sends after retry or rotation. A first-send milestone does not require a delivery receipt that may never arrive.

## 5. Ask at the moment of need · P2

- [ ] Keep notification privacy effective before the first possible notification, including devices with permission already granted. Preserve explicit choices and safe defaults. Offer reply alerts after a first exchange or earlier by request. Explain lock-screen and history exposure before enabling them. Denial must never prevent chat.
- [ ] Keep crash reporting optional with existing consent semantics. Move the prompt out of the critical path. Keep background battery guidance contextual for delayed delivery. Never require unrestricted battery access to finish.
- [ ] Offer a dismissible identity backup reminder after first use. Route to the existing backup flow. Explain what losing the local identity means. Respect restored users and prior dismissals. Avoid stacking prompts or covering the composer.

## Acceptance and rollout

1. **First fix relay recovery.** Extend `PropagationNodeManagerTest`, failure mapping, Python state translation and IPC tests with a fake clock. Cover fresh and existing assignments, empty success, immediate failure, stale idle, duplicate callbacks, access denial, failed apply, manual switch during sync, disabled retrieval, no candidates, cooldown expiry, network loss and identity changes. Assert bounded attempts and no duplicate outbound sends.
2. **Then verify connectivity.** Exercise denied permissions, failed first TCP endpoint, no internet, local Wi-Fi with zero peers, Bluetooth only, RNode only, custom endpoint, shared instance, restart during setup, skip, restore and offline continuation. Assert zero public connection attempts without consent.
3. **Then ship the first-chat and status surfaces.** Extend Chats, shared peer search and onboarding Compose tests. Verify Text and Voice FAB semantics, cold-start QR, search recovery, first-message drafts, offline status, deep links and Back. Test narrow phones, large text, screen readers, RTL, landscape, dynamic schemes and reduced motion.
4. **Finish with progressive prompts.** Test privacy settings before any notification, denied permissions and reminder dismissal. Run a two-device walkthrough with a trusted test contact over local Wi-Fi and separately over community TCP. Verify a direct first delivery with no working relay, then an offline retrieval using a working test node. Use explicit test messages only.
5. **Evaluate the outcome.** In consented usability sessions record time to first usable connection, time to find New message, first delivery outcome, recovery time after a broken relay and whether the user can explain an empty successful check. Compare with the baseline. Do not collect addresses, message contents, QR payloads or network topology. Release relay recovery and UI changes independently so each can be rolled back without losing preferences, drafts or existing contacts.
