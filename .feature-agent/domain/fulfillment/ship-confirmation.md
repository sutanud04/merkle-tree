# Ship confirmation

**Subdomain:** Fulfillment  
**Status:** Proposed business metadata; not implemented  
**Index:** [Domain map](../MAP.md)

## Business purpose and boundary

Proposed purpose: record that specified order items have shipped, including the
shipment reference and tracking details when available. Confirmation is not
proof of delivery and does not itself authorize or capture a payment.

Fulfillment would own shipment facts. Checkout would supply the agreed payment
eligibility state from [payment authorization](../checkout/payment-authorization.md).
The exact handoff is not implemented or confirmed.

## Proposed workflow

1. Receive an order reference, shipment reference, shipped items/quantities,
   and relevant carrier/tracking information.
2. Verify that the order and quantities are eligible for shipment.
3. Apply the agreed duplicate-confirmation and correction rules.
4. Persist the shipment outcome and update the relevant fulfillment state.
5. Notify downstream consumers only if notification/event contracts are required
   and explicitly defined.

These steps are planning context, not current execution behavior.

## Rules and failures to define

- Partial shipments, multiple shipments, and quantity accounting.
- The payment state required before confirmation and ownership of that check.
- Confirmation timing and source of truth: warehouse, carrier, or another system.
- Duplicate or conflicting confirmations and correction/cancellation behavior.
- Unknown orders, invalid quantities, persistence failures, and notification
  retries.

No shipment model, inventory integration, carrier adapter, order state machine,
event bus, or persistence layer is implemented.

## Code mapping

**Business entry point, model, integration, and tests:** none exist.

Potential shared utility, only if snapshot comparison is required:

| Existing symbol | Actual behavior | Boundary |
| --- | --- | --- |
| `MemoryBasedMerkleTree.isIdentical` | Compares two trees recursively | Does not verify carrier or shipment authenticity |
| `MemoryBasedMerkleTree.reconstruct` | Returns a tree built from the supplied order of values | Does not update the stored root or shipment state |
| `MerkleNode.getValue` / child accessors | Exposes node hashes and structure | Provides no shipment metadata or durable history |

Source: `src/main/java/com/innovation/merkle/MemoryBasedMerkleTree.java` and
`src/main/java/com/innovation/model/MerkleNode.java`.
Existing technical examples: `src/test/java/MemoryBasedMerkleTreeTest.java`.
See [library constraints](../MAP.md#library-behavior-relevant-to-future-integrations)
before designing snapshot comparison or reconstruction.

## Feature-planning questions

Confirm the source of shipment facts, eligibility contract, partial-shipment
rules, identifiers, persistence needs, correction semantics, and downstream
notifications. Then identify actual code locations and add business tests for
full/partial confirmation, duplicates, invalid quantities, and handoff failures.
