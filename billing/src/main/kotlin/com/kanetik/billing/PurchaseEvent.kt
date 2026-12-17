package com.kanetik.billing

import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.Purchase
import com.kanetik.billing.exception.BillingException

/**
 * A single purchase event emitted by [BillingPurchaseUpdatesOwner.observePurchaseUpdates].
 *
 * # ⚠️ NEVER TREAT `event.purchases` FROM A [FlowOutcome] AS OWNED STATE
 *
 * `PurchaseEvent` is intentionally a marker interface with **no `purchases`
 * property**. Reading purchases requires narrowing to one of the two sealed
 * roots — [OwnedPurchases] or [FlowOutcome] — first (or to the standalone
 * [PurchaseRevoked] event, which carries no `Purchase` objects at all). This
 * split exists because the categories carry semantically different payloads,
 * and treating them uniformly is the most common silent footgun in
 * entitlement code:
 *
 *  - **[OwnedPurchases]** — owned-state updates. Variants ([OwnedPurchases.Live],
 *    [OwnedPurchases.Recovered], [OwnedPurchases.Snapshot]) report purchases
 *    the user owns that need acknowledgement / consume / entitlement grant. Hand each to
 *    [com.kanetik.billing.BillingActions.handlePurchase] and merge into your
 *    own entitlement state — apart from [OwnedPurchases.Snapshot], these
 *    events are **incremental updates, not authoritative owned-state
 *    snapshots** (see each variant's KDoc for the specific shape). For managed entitlement state, use
 *    [com.kanetik.billing.entitlement.EntitlementCache].
 *  - **[FlowOutcome]** — purchase-flow attempt outcomes. Variants
 *    ([FlowOutcome.Pending], [FlowOutcome.Canceled],
 *    [FlowOutcome.ItemAlreadyOwned], [FlowOutcome.ItemUnavailable],
 *    [FlowOutcome.UserBillingError], [FlowOutcome.Failure],
 *    [FlowOutcome.UnknownResponse]) report what
 *    *happened* on a single launch attempt. The `purchases` lists are
 *    typically empty (or, for `Pending`, purchases that haven't completed
 *    yet) and **must not** be written to an entitlement cache — doing so
 *    silently corrupts state.
 *  - **[PurchaseRevoked]** — external revocation signal pushed in by the
 *    consumer via [com.kanetik.billing.BillingRepository.emitExternalRevocation].
 *    Carries a `purchaseToken` + [RevocationReason] rather than a `Purchase`;
 *    the library is transport-agnostic, so the consumer decodes RTDN /
 *    Pub/Sub / FCM (or polling, deeplinks, etc.) and emits the typed event
 *    here so revocations flow alongside normal purchase outcomes.
 *
 * The marker-interface design forces every consumer to narrow to a root (or
 * to [PurchaseRevoked]) before reading purchases, which makes the
 * FlowOutcome-isn't-owned-state rule a compile-time concern rather than a
 * runtime convention.
 *
 * ## Branch shape
 *
 * ```
 * billing.observePurchaseUpdates().collect { event ->
 *     when (event) {
 *         is OwnedPurchases.Live -> event.purchases.forEach { handleAndGrant(it) }
 *         is OwnedPurchases.Recovered -> event.purchases.forEach { handleAndGrant(it) }
 *         is OwnedPurchases.Snapshot -> event.purchases.forEach { handleAndGrant(it) }
 *         is FlowOutcome.Pending -> showPendingNotice() // do NOT grant
 *         is FlowOutcome.Canceled -> {}
 *         is FlowOutcome.ItemAlreadyOwned -> restoreEntitlement()
 *         is FlowOutcome.ItemUnavailable -> showSoldOut()
 *         is FlowOutcome.UserBillingError -> showBillingIssue()
 *         is FlowOutcome.Failure -> showError(event.exception.userFacingCategory)
 *         is FlowOutcome.UnknownResponse -> reportFailure(event.code)
 *         is PurchaseRevoked -> revokeEntitlement(event.purchaseToken, event.reason)
 *     }
 * }
 * ```
 *
 * Or, when the owned-state arms are identical:
 *
 * ```
 * when (event) {
 *     is OwnedPurchases -> event.purchases.forEach { handleAndGrant(it) }
 *     is FlowOutcome -> { /* surface UX per sub-variant */ }
 *     is PurchaseRevoked -> revokeEntitlement(event.purchaseToken, event.reason)
 * }
 * ```
 *
 * ## Granting entitlement (multi-quantity)
 *
 * For consumables, always grant each `purchase.productsList` entry's `quantity` units, not 1. Play supports
 * multi-quantity purchases (the Play Console flag must be enabled, and you can cap
 * via `BillingFlowParams`). The field defaults to 1 so single-unit code keeps
 * working — but ignoring it on a multi-quantity purchase silently under-grants.
 *
 * ## Replay semantics
 *
 * [FlowOutcome] events and [OwnedPurchases.Live] events **do not replay** to
 * re-attached subscribers — a `repeatOnLifecycle` collector that comes back
 * after a configuration change does not see the previous live event again.
 * This is the right semantic for purchase-flow outcomes and live owned-state
 * updates: the entitlement grant and any one-shot UX (confetti, toasts,
 * analytics) fired exactly once when the event arrived; replaying them on
 * rotation would be a bug.
 *
 * [OwnedPurchases.Recovered] events **do replay** to a late subscriber via a
 * separate recovery channel with `replay = 1`. The auto-sweep can fire on
 * connect before the consumer's collector attaches; the replay ensures the
 * recovered purchase isn't lost. `observePurchaseUpdates()`'s `map` reads
 * the library's internal acked-token set on each delivery and filters the
 * cached snapshot against it, so a re-attached subscriber that has already
 * handled the recovered purchase receives the cache re-filtered against the
 * current acked set — not the stale pre-ack snapshot. See the
 * [OwnedPurchases.Recovered] KDoc.
 *
 * [OwnedPurchases.Snapshot] events also replay to a re-attached subscriber
 * (`replay = 1`), unfiltered: the replayed snapshot can predate
 * [OwnedPurchases.Live] events the subscriber has already handled.
 *
 * [PurchaseRevoked] events flow through their own dedicated `replay = 16`
 * channel: revocations arriving before a subscriber attaches (the FCM
 * listener decoded the RTDN payload and called
 * [com.kanetik.billing.BillingRepository.emitExternalRevocation] before the
 * UI was ready to observe) must not be lost — and a small burst of
 * revocations (multi-product chargebacks, several payloads at process
 * start) shouldn't collapse to one. A re-attached collector replays its
 * share of the cache; gate by `purchaseToken` if your handler isn't
 * idempotent.
 */
public sealed interface PurchaseEvent

/**
 * Owned-state events: purchases the user owns that need acknowledgement /
 * consume / entitlement grant.
 *
 * **These are incremental updates, not authoritative owned-state snapshots,
 * except [Snapshot].** Specifically:
 *  - [Live] carries the `PURCHASED`-or-`UNSPECIFIED_STATE` subset of an `OK`
 *    callback (see [Live]'s KDoc); it is not "everything the user owns
 *    right now." [Live] and [Recovered] are filtered to non-empty
 *    before delivery.
 *  - [Recovered] carries only the `PURCHASED && !isAcknowledged` subset
 *    discovered by the auto-sweep — it is not the full owned set either.
 *  - [Snapshot] carries every `PURCHASED` purchase (acknowledged or not) as
 *    of a [com.kanetik.billing.BillingPurchaseUpdatesOwner.refreshPurchases]
 *    call — the one variant that is a full owned-state snapshot.
 *
 * **Cache pattern: merge, do not replace.** Hand each event's purchases to
 * [com.kanetik.billing.BillingActions.handlePurchase] and merge granted
 * entitlement into your own state on [HandlePurchaseResult.Success] or
 * [HandlePurchaseResult.AlreadyAcknowledged]. Replacing your cache with
 * `event.purchases` will drop entitlement on every `Recovered` sweep that
 * doesn't see the full owned set (a [Live] event with `purchases.isEmpty()`
 * is never delivered — see [Live]). For managed entitlement state, use
 * [com.kanetik.billing.entitlement.EntitlementCache], which handles the
 * merge logic internally.
 *
 * Three variants, semantically identical for handling, distinct for UX:
 *  - [Live] — completed via the active purchase flow. Fire confetti / "thanks!"
 *    UX from this branch.
 *  - [Recovered] — discovered by the library's auto-sweep on connect.
 *    Background reconciliation; do not fire user-initiated UX.
 *  - [Snapshot] — the result of a consumer-triggered
 *    [com.kanetik.billing.BillingPurchaseUpdatesOwner.refreshPurchases] call.
 *    Background reconciliation; do not fire user-initiated UX.
 *
 * For each `PURCHASED`-state purchase: hand it to
 * [com.kanetik.billing.BillingActions.handlePurchase] (with `consume = true`
 * for consumables, `false` otherwise) to satisfy Play's acknowledgement
 * requirement. Read each `Purchase.getProductsList()` entry's `quantity` when granting consumable
 * entitlement (defaults to 1; multi-quantity purchases under-grant if
 * ignored).
 */
public sealed class OwnedPurchases : PurchaseEvent {
    public abstract val purchases: List<Purchase>

    /**
     * Live owned-purchases update with `BillingResponseCode == OK` —
     * typically a purchase that just completed via
     * [com.kanetik.billing.BillingActions.launchFlow], but also covers
     * `UNSPECIFIED_STATE` purchases (rare, undocumented PBL state;
     * `handlePurchase` no-ops on these and returns
     * [com.kanetik.billing.HandlePurchaseResult.NotPurchased]).
     *
     * The channel is filtered to non-empty: PBL occasionally fires the
     * listener with no purchases at all, and the library drops those at the
     * source rather than forwarding `Live(emptyList())` (no actionable
     * signal; symmetric with the [Recovered] empty-filter).
     *
     * For each `PURCHASED`-state entry: hand it to
     * [com.kanetik.billing.BillingActions.handlePurchase] (with
     * `consume = true` for consumables, `false` otherwise) to satisfy
     * Play's acknowledgement requirement. For consumables, read
     * each `purchase.productsList` entry's `quantity` when granting entitlement — see the
     * [PurchaseEvent] multi-quantity note.
     */
    public data class Live(override val purchases: List<Purchase>) : OwnedPurchases()

    /**
     * `PURCHASED && !isAcknowledged` purchases discovered by the library's
     * automatic sweep on each successful Play Billing connection, and by the
     * extra sweep it runs after a failed acknowledge / consume.
     *
     * **Same handling as [Live]** — call
     * [com.kanetik.billing.BillingActions.handlePurchase] (with `consume = true`
     * for consumables, `false` otherwise) to acknowledge / consume them and
     * grant entitlement.
     *
     * The variant exists so consumer UX can distinguish background recovery
     * from user-initiated purchases (don't fire confetti for recovered
     * purchases — the user didn't just tap Buy). The handle-and-grant code is
     * identical for one-time products; only the surrounding UX differs.
     *
     * **⚠️ Subscription replacements need special handling (until v0.2.0).**
     * Subscription upgrade/downgrade/crossgrade purchases carry a non-null
     * `linkedPurchaseToken` pointing at the prior subscription. Treating them
     * as fresh grants double-grants entitlement on plan changes. Until v0.2.0
     * ships the typed `SubscriptionReplacement` variant (see the [Roadmap](https://kanetik.github.io/billing-library/roadmap/)),
     * consumers handling subscriptions need to parse `purchase.originalJson`
     * for the `linkedPurchaseToken` field — PBL's [Purchase] API doesn't
     * expose a getter for it (`Purchase.AccountIdentifiers` only carries
     * `obfuscatedAccountId` / `obfuscatedProfileId`):
     *
     * ```
     * fun Purchase.linkedPurchaseToken(): String? = try {
     *     org.json.JSONObject(originalJson)
     *         .optString("linkedPurchaseToken")
     *         .takeIf { it.isNotEmpty() }
     * } catch (e: org.json.JSONException) { null }
     * ```
     *
     * Treat a non-null result as a plan change rather than a fresh purchase
     * (invalidate the old token, grant against the new one). One-time
     * products never carry a `linkedPurchaseToken`, so IAP-only apps are
     * unaffected.
     *
     * **The library tracks acknowledged tokens internally and filters them
     * out of `Recovered` at delivery time.** `BillingClientStorage` maintains
     * a `MutableStateFlow<Set<String>>` of tokens passed through
     * [com.kanetik.billing.BillingActions.acknowledgePurchase] /
     * [com.kanetik.billing.BillingActions.consumePurchase] (including via
     * [com.kanetik.billing.BillingActions.handlePurchase]). The recovery
     * channel still holds the raw sweep result (including any acked tokens
     * Play hasn't propagated yet) in its `replay = 1` cache, but
     * `observePurchaseUpdates()`'s `map` reads the acked-token set on every
     * delivery — so both fresh sweep emissions AND the replay slot delivered
     * to a late subscriber are filtered against the current set. If every
     * purchase in the cache is already acknowledged, the filter produces an
     * empty `Recovered` which is dropped before delivery, so the subscriber
     * sees nothing (rather than a stale `Recovered` for already-handled
     * purchases). Consumers no longer need to maintain their own `Set<String>`
     * dedupe. The set's lifetime is tied to the [BillingClientStorage]
     * instance — typically the singleton repository's lifetime, often the
     * process. Growth is bounded by purchase activity and is not cleared on
     * connection-share teardown; in practice this is a handful of entries
     * per session, but the docs are honest about the unbounded-in-theory
     * shape so a long-lived process on a power user can't surprise a future
     * maintainer.
     *
     * Idempotent handling is still a good idea if you trigger one-shot UX off
     * `Recovered` (badge animations, analytics events, etc.) — but the
     * dedupe `Set<String>` consumers used to need is no longer required.
     *
     * **Only acknowledge / consume succeeds count as "handled".** A
     * [HandlePurchaseResult.Failure] does not mark the token as acknowledged —
     * the next sweep still surfaces the purchase so the consumer can retry.
     *
     * [Live] events do not need this dedupe — they go through a
     * separate `replay = 0` channel.
     *
     * **Why recovery matters:** Play auto-refunds purchases that aren't
     * acknowledged within 3 days. App crashes, network failures, or force-quits
     * mid-acknowledge leave purchases stranded — without a recovery sweep on
     * the next launch, the user paid and gets refunded with no entitlement.
     *
     * The connect-time sweep is disabled via
     * [com.kanetik.billing.BillingRepositoryCreator.create]'s
     * `recoverPurchasesOnConnect = false` parameter (default is `true`); the
     * sweep after a failed acknowledge / consume runs either way.
     */
    public data class Recovered(override val purchases: List<Purchase>) : OwnedPurchases()

    public data class Snapshot(override val purchases: List<Purchase>) : OwnedPurchases()
}

/**
 * Purchase-flow attempt outcomes. These describe what *happened* on a single
 * launch attempt, not what the user owns. **Do not write `purchases` from a
 * [FlowOutcome] to your entitlement cache** — for [Pending] those purchases
 * haven't completed yet, and for the rest the list is typically empty.
 *
 * The variants:
 *  - [Pending] — purchases that completed at the protocol level but await
 *    confirmation. Wait for a matching [OwnedPurchases.Live] before granting.
 *  - [Canceled] — user dismissed the flow.
 *  - [ItemAlreadyOwned] — non-consumable already owned; treat as already-granted
 *    (restore entitlement from your own records).
 *  - [ItemUnavailable] — product not available (region, country, etc.).
 *  - [UserBillingError] — Play reported a user-side billing problem during
 *    the purchase attempt (payment declined, Play Store out of date,
 *    unsupported country, purchases disabled by an enterprise admin, or Play
 *    Store blocked by the OEM). Play has typically already shown the user
 *    feedback about it; a generic "something went wrong, try again" message
 *    is Google's own recommended handling.
 *  - [Failure] — Play returned another typed-failure response code (network
 *    error, service unavailable, etc.). Carries the matching
 *    [com.kanetik.billing.exception.BillingException] subtype so consumers can
 *    branch on `userFacingCategory` / `retryType` without re-deriving.
 *  - [UnknownResponse] — anything else (raw response code in [UnknownResponse.code]).
 */
public sealed class FlowOutcome : PurchaseEvent {
    public abstract val purchases: List<Purchase>
    public abstract val result: BillingResult

    /**
     * Purchases that completed at the protocol level but await confirmation
     * (cash payments, deferred billing, prepaid plans on PBL 7+).
     *
     * **Cardinal rule: do NOT acknowledge / consume / grant entitlement on a
     * Pending purchase.** The deferred payment may still fail. Wait for the
     * matching [OwnedPurchases.Live] update that arrives when the payment
     * confirms; act on entitlement then. Granting entitlement on Pending is
     * the most common bug in PBL integrations — even Google's own samples
     * have gotten this wrong.
     */
    public data class Pending(
        override val purchases: List<Purchase>,
        override val result: BillingResult,
    ) : FlowOutcome() {
        override fun equals(other: Any?): Boolean = other is Pending && purchases == other.purchases
        override fun hashCode(): Int = purchases.hashCode()
    }

    /** User dismissed the purchase flow. `purchases` is typically empty. */
    public data class Canceled(
        override val purchases: List<Purchase>,
        override val result: BillingResult,
    ) : FlowOutcome() {
        override fun equals(other: Any?): Boolean = other is Canceled && purchases == other.purchases
        override fun hashCode(): Int = purchases.hashCode()
    }

    /**
     * Non-consumable already owned. Treat as already-granted: restore
     * entitlement from your own records rather than surfacing an error.
     * `purchases` is typically empty.
     */
    public data class ItemAlreadyOwned(
        override val purchases: List<Purchase>,
        override val result: BillingResult,
    ) : FlowOutcome() {
        override fun equals(other: Any?): Boolean = other is ItemAlreadyOwned && purchases == other.purchases
        override fun hashCode(): Int = purchases.hashCode()
    }

    /**
     * Product not available for this user (region, country, configuration).
     * `purchases` is typically empty.
     */
    public data class ItemUnavailable(
        override val purchases: List<Purchase>,
        override val result: BillingResult,
    ) : FlowOutcome() {
        override fun equals(other: Any?): Boolean = other is ItemUnavailable && purchases == other.purchases
        override fun hashCode(): Int = purchases.hashCode()
    }

    public data class UserBillingError(
        override val purchases: List<Purchase>,
        override val result: BillingResult,
    ) : FlowOutcome() {
        override fun equals(other: Any?): Boolean = other is UserBillingError && purchases == other.purchases
        override fun hashCode(): Int = purchases.hashCode()
    }

    /**
     * A purchase-flow callback that surfaced a typed [BillingException] subtype
     * Play Billing classifies as a failure (network error, service
     * unavailable, etc. — `BILLING_UNAVAILABLE` routes to [UserBillingError]
     * instead). Carries the original exception so consumers can branch on
     * subtype, [BillingException.userFacingCategory], or
     * [BillingException.retryType] without re-deriving from response codes.
     *
     * `purchases` is whatever Play returned in the failing callback — typically
     * empty, but preserved here for symmetry with the other variants.
     *
     * Library-internal entitlement helpers (e.g. `EntitlementCache` in
     * [com.kanetik.billing.entitlement]) treat this variant as a no-op — it
     * carries no product id, so an existing grant can't be reliably
     * attributed to the failing attempt. Most consumer code can treat
     * Failure the same way it would treat [UnknownResponse] — surface a
     * "couldn't reach Play, try again" message from [BillingException.userFacingCategory].
     */
    public data class Failure(
        public val exception: BillingException,
        override val purchases: List<Purchase>,
        override val result: BillingResult,
    ) : FlowOutcome() {
        override fun equals(other: Any?): Boolean =
            other is Failure && exception == other.exception && purchases == other.purchases
        override fun hashCode(): Int = 31 * exception.hashCode() + purchases.hashCode()
    }

    /**
     * Any response code outside the documented set above. Raw integer code
     * preserved in [code] for diagnostics; `purchases` is typically empty.
     */
    public data class UnknownResponse(
        val code: Int,
        override val purchases: List<Purchase>,
        override val result: BillingResult,
    ) : FlowOutcome() {
        override fun equals(other: Any?): Boolean =
            other is UnknownResponse && code == other.code && purchases == other.purchases
        override fun hashCode(): Int = 31 * code + purchases.hashCode()
    }
}

/**
 * A synthetic revocation event pushed into
 * [BillingPurchaseUpdatesOwner.observePurchaseUpdates] by a consumer via
 * [BillingRepository.emitExternalRevocation]. Carries the affected
 * `purchaseToken` and a [RevocationReason] bucket describing why the
 * entitlement was revoked.
 *
 * `PurchaseRevoked` is neither owned-state ([OwnedPurchases]) nor a flow
 * attempt outcome ([FlowOutcome]) — it's a third category implemented
 * directly on [PurchaseEvent]. The event carries no Play [Purchase] objects
 * (the source is a server-side notification carrying a token, not a
 * re-issued PBL purchase callback), which is why this type lives outside
 * the two `purchases`-bearing sealed roots.
 *
 * The library is transport-agnostic: it does **not** subscribe to FCM,
 * Real-Time Developer Notifications (RTDN), Pub/Sub, or any server-side
 * channel. Consumers driving server-side revocation are responsible for
 * decoding the transport (RTDN→Pub/Sub→FCM, polling, deeplinks, etc.)
 * into a `(purchaseToken, reason)` pair and pushing it through the emit
 * API. The single sealed-flow consumer in your app then handles
 * revocations alongside normal purchase outcomes, instead of maintaining
 * a parallel pipeline.
 *
 * Routed through a dedicated `replay = 16` channel so revocations arriving
 * before a subscriber attaches survive — see the [PurchaseEvent]-level
 * "Replay semantics" notes for the full picture.
 */
public data class PurchaseRevoked(
    val purchaseToken: String,
    val reason: RevocationReason,
) : PurchaseEvent

/**
 * Why a purchase was revoked, as decoded by the consumer from the originating
 * transport (RTDN payload, server reconciliation result, support-tool action,
 * etc.). The library does not validate the mapping — the enum exists to give
 * downstream collectors a typed switch for differentiated UX (e.g. a
 * chargeback might warrant a security-flag entry while a refund warrants a
 * neutral "we've reversed your purchase" notice).
 */
public enum class RevocationReason {
    /**
     * Play refunded the purchase — either user-initiated (the user requested
     * a refund through Play Store / Google Pay) or merchant-initiated (your
     * support team issued a refund via the Play Console or the Voided
     * Purchases API). Source channels differ by product type:
     *  - **Subscriptions:** RTDN `SubscriptionNotification.notificationType =
     *    SUBSCRIPTION_REVOKED` when the revocation source is a refund.
     *  - **One-time products:** RTDN does not currently emit a "refunded"
     *    notification type for one-time products (only `PURCHASED` and
     *    `CANCELED`). Track these via the
     *    [Voided Purchases API](https://developer.android.com/google/play/billing/voided-purchases-api)
     *    on your backend, then push them through `emitExternalRevocation`
     *    on the client (e.g., via FCM).
     *
     * Revoke entitlement; consider a neutral confirmation toast.
     */
    Refunded,

    /**
     * A chargeback / payment dispute was resolved against the merchant — the
     * cardholder's bank reversed the charge. Distinct from [Refunded]
     * because chargebacks frequently warrant a security-policy response
     * (flag the account, revoke promotional credit, block re-purchase from
     * the same payment method) on top of plain entitlement revocation.
     * Consumers wiring their backend's chargeback webhook map to this value.
     */
    Chargeback,

    /**
     * A subscription has fully expired — auto-renew was canceled and the
     * paid-through period (plus any grace period) has elapsed, so Play has
     * stopped billing and the user no longer has active entitlement.
     * Subscription consumers map RTDN `SubscriptionNotification`
     * `SUBSCRIPTION_EXPIRED` to this value (PBL distinguishes the active
     * "auto-renew off but still paid through" `SUBSCRIPTION_CANCELED` state
     * from the terminal `SUBSCRIPTION_EXPIRED` state — only the latter
     * actually revokes entitlement). Included for forward compatibility —
     * the v0.1.x library does **not** emit this itself (subscription
     * helpers ship in v0.2.0); consumers running their own subscription
     * reconciliation can use this bucket today and the v0.2.0 helpers
     * will surface the same value automatically.
     */
    SubscriptionExpired,

    /**
     * Other revocation source — consumer-supplied. Use when none of the
     * specific reasons fit (e.g. a support agent revoked entitlement
     * manually for a TOS violation, a fraud-detection system flagged the
     * purchase, a server-side reconciliation discovered the purchase no
     * longer exists in Play, etc.). The library does not interpret this
     * value beyond passing it through.
     */
    Other,
}
