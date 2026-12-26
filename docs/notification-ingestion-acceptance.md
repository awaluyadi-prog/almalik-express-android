# Notification ingestion acceptance rules

This document is the implementation and regression-test contract for notification ingestion. It does not claim that every wording below is a verified bank template; the exact bank samples remain the source of truth for literal parsing.

## Sources
- Shellan / Al-Qutaibi wallet notifications.
- East Yemen Bank / Sharq / Thawani Cash notifications.
- Al Kuraimi / Kuraimi Jawal / Um Floos notifications.
- Previously approved EasyCash and Haseb Payment samples remain supported as additional payment-provider sources; when their notification says only generic “ريال” or omits currency, it is retained for review rather than guessed.
- Visible WhatsApp notifications from WhatsApp and WhatsApp Business only.
- SMS is not an ingestion source.

## Operation families to recognize
- Incoming: cash deposit, deposit to account, incoming transfer/remittance, received payment, amount credited, and amount added to account/wallet.
- Outgoing: purchase/payment, merchant purchase, bill/service payment, recharge/top-up, amount deducted, outgoing transfer, and withdrawal.
- A parser must require explicit direction evidence. A generic word such as "payment", "transfer", "deposit", "purchase", or a balance figure alone is insufficient.
- Parse only positive transaction amounts with one of YER, SAR, USD. Never infer currency from the current balance.
- Extract transaction amount, currency, reference/voucher/entry number, sender or recipient, account/wallet, merchant/purpose, transaction date/time, and original notification text where present.
- Do not use a later balance as the transaction amount.

## Direction and safety invariants
- Incoming and outgoing are separate operation identities. Never match, merge, or deduplicate across opposite directions.
- An incomplete, conflicting, or ambiguous notification is retained in review; it must not enter confirmed totals.
- Same-source repeated delivery is idempotent by notification fingerprint. A reformatted replay may be suppressed only when its unique reference, amount, currency, direction, and party all match; a reused reference with conflicting data is held for review.
- Cross-source linking is limited to a bank/app notification paired with WhatsApp. Direction, amount, currency, reference, and party must agree. Different bank sources are never automatically merged; a reference conflict is review-only.
- If a reference is absent or differs, fuzzy linking is allowed only with a unique, high-confidence match on direction, amount, currency, sender identity, and a narrow timestamp window. Multiple candidates, uncertain identity, or incomplete time means no automatic merge.
- Linking another source annotates the existing operation and preserves the original source evidence; it must not create a second operation.
- WhatsApp multipart notifications may be assembled from a short, same-sender tail in the current MessagingStyle notification, or across consecutive notifications only when the conversation title and sender identity match within 90 seconds. At most three prior fragments plus the current message may be combined, and only when they form one transaction with one amount. Complete individual messages, multiple amounts, different senders/conversations, or ambiguous groups are never combined.
- A financial-looking alert that cannot be parsed safely is saved in the existing review area as an unclassified alert, with its original text and source. It is not silently discarded or forced into an incoming/outgoing total; the operator can manually classify it or dismiss it as non-financial.
- An unclassified alert can be converted manually only after the operator selects incoming/outgoing; its original source is locked and the transaction timestamp can be corrected. Conversion uses the same deduplication and cross-source matching path as automatic parsing.
- Once an unclassified alert is successfully converted into an operation, its matching inbox entry is cleared. Previously stored fragments are removed only when they were part of a validated assembly or share the same unique reference.
- Keep the original raw text for audit and manual correction.
- Do not parse the excluded Shellan wording described by the user as an "إيداع تم إرساله من شلن مشتريات" notification pattern as a valid deposit template.

## Regression cases required before release
- Each known sample for the three banks, EasyCash, Haseb Payment, and each newly added operation family.
- Arabic-Indic and Persian digits, Arabic spelling variants, separators, and currency labels.
- Incoming vs outgoing classification, including ambiguous wording that must be rejected or reviewed.
- Same-source duplicate replay, same reference with different payload, and bank-to-WhatsApp same-transfer linking.
- Different amount/currency/reference, opposite direction, different bank sources, ambiguous candidates, and repeated amounts must never be incorrectly merged.
- Missing reference/date/name/account and malformed amounts go to review.
- WhatsApp single-message, same-notification multipart, and same-conversation cross-notification extraction without pulling old conversation history.
- Listener permission, service reconnect, background delivery, and reboot/device validation on the target Android 14 phone.

## Scope protection
Preserve the existing app UI, reports, closures, currencies, local encrypted database, PIN/biometric security, and all unrelated operation workflows. No cloud sync, SMS ingestion, or unrelated feature additions.
