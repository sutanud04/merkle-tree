# Tax capture

**Subdomain:** Checkout  
**Status:** Proposed business metadata; not implemented  
**Index:** [Domain map](../MAP.md)

## Business purpose and boundary

Proposed purpose: establish the tax amount and supporting tax details for an
order before its payable total is finalized. "Tax capture" is ambiguous: confirm
whether it means calculation, recording a quote, finalizing a tax transaction,
or remitting tax. This document does not choose that meaning.

Checkout would own the tax-related order data. Payment authorization consumes a
confirmed payable total; it should not calculate tax itself.

## Proposed workflow

1. Receive order lines, prices, discounts, currency, and relevant addresses.
2. Validate required inputs and obtain tax details from the agreed calculation
   mechanism.
3. Record the result against the applicable order revision.
4. Make the resulting total available to
   [payment authorization](payment-authorization.md).
5. Re-evaluate tax when relevant order inputs change.

These steps are planning context, not current execution behavior.

## Rules and failures to define

- Jurisdiction selection, taxable items, exemptions, rounding, and currency.
- Quote lifetime and the point at which a tax result becomes final.
- Handling changes after payment authorization or shipment.
- Missing address data, unavailable tax providers, and invalid or expired quotes.
- Retry and duplicate-request behavior if recording tax has external effects.

No tax rules, provider contract, database schema, or error policy is implemented.

## Code mapping

**Business entry point, model, integration, and tests:** none exist.

Potential shared utility, only if snapshot comparison is required:

| Existing symbol | Actual behavior | Boundary |
| --- | --- | --- |
| `MemoryBasedMerkleTree.Builder.keySpaces` / `build` | Constructs a tree from a supported-value list | Does not calculate or record tax |
| `MemoryBasedMerkleTree.isIdentical` | Compares two trees recursively | Does not validate a tax quote |
| `MerkleTreeUtil.isWrapperClass` | Checks supported value types | Does not support arbitrary tax records |

Source: `src/main/java/com/innovation/merkle/MemoryBasedMerkleTree.java` and
`src/main/java/com/innovation/util/MerkleTreeUtil.java`.
Existing technical examples: `src/test/java/MemoryBasedMerkleTreeTest.java`.
See [library constraints](../MAP.md#library-behavior-relevant-to-future-integrations)
before designing any record-to-hash adapter.

## Feature-planning questions

Confirm the meaning of capture, tax authority/provider, required input/output
contract, order revision ownership, persistence needs, and failure behavior.
Then identify the real code locations and add business tests for the agreed
calculation/recording behavior, stale results, and relevant failures.
