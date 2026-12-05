# Payment authorization

**Subdomain:** Checkout  
**Status:** Proposed business metadata; not implemented  
**Index:** [Domain map](../MAP.md)

## Business purpose and boundary

Proposed purpose: obtain a payment provider's authorization for a confirmed order
amount. Authorization is distinct from capture, settlement, refund, or shipment.
None of those payment operations currently exists in this repository.

Checkout would own the authorization outcome and its association with an order
revision. Tax details come from [tax capture](tax-capture.md); the contract for
fulfillment eligibility remains to be defined.

## Proposed workflow

1. Receive the confirmed order amount, currency, and a provider-approved payment
   reference.
2. Validate order eligibility and any required tax result.
3. Request authorization using an agreed duplicate-request strategy.
4. Record the provider reference and outcome against the order revision.
5. Expose eligibility to [ship confirmation](../fulfillment/ship-confirmation.md)
   only under an explicitly agreed business rule.

These steps are planning context, not current execution behavior.

## Rules and failures to define

- Authorization lifetime, permitted amount changes, and reauthorization.
- Whether shipping requires authorization, capture, or another payment state.
- Declines versus timeouts or unknown outcomes; reconciliation before retrying
  an operation that may already have succeeded.
- Duplicate requests, provider callbacks, cancellation, and authorization voiding.
- Payment-data handling: prefer provider references; do not put raw credentials
  or payment-card data into domain metadata or hash inputs.

No provider, payment state machine, idempotency storage, or callback handler is
implemented.

## Code mapping

**Business entry point, model, integration, and tests:** none exist.

Potential shared utility, only if snapshot comparison is required:

| Existing symbol | Actual behavior | Boundary |
| --- | --- | --- |
| `MemoryBasedMerkleTree.Builder.build` | Constructs a SHA-256 tree of supported values | Does not contact a payment provider |
| `MemoryBasedMerkleTree.isIdentical` | Compares tree contents and structure | Does not approve payment or enforce idempotency |
| `MerkleTree.getNode` | Exposes the stored root | Is not a payment receipt or durable transaction record |

Source: `src/main/java/com/innovation/merkle/MemoryBasedMerkleTree.java` and
`src/main/java/com/innovation/merkle/MerkleTree.java`.
Existing technical examples: `src/test/java/MemoryBasedMerkleTreeTest.java`.
See [library constraints](../MAP.md#library-behavior-relevant-to-future-integrations)
before using hashes as reconciliation aids.

## Feature-planning questions

Confirm the payment provider, authorization contract, permitted payment states,
tax dependency, timeout/reconciliation policy, and fulfillment handoff.
Then identify actual code locations and add business tests for approval,
decline, duplicates, uncertain outcomes, and amount/revision changes.
