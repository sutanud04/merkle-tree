# Domain map

## Purpose and source of truth

Start here to understand business boundaries before planning a feature. Each
subfolder represents a subdomain; each document describes one capability, its
workflow, dependencies, constraints, and implementation mapping.

**Repository reality:** this repository is a Java, in-memory Merkle-tree library.
Checkout and fulfillment are requested domain scaffolding, not implemented
commerce features. Their workflows below are proposed context for future work,
not established requirements. Confirm them before implementation.

## Domain layout

| Subdomain | Capability | Metadata | Implementation status |
| --- | --- | --- | --- |
| Checkout | Tax capture | [tax-capture.md](checkout/tax-capture.md) | Proposed; no business implementation |
| Checkout | Payment authorization | [payment-authorization.md](checkout/payment-authorization.md) | Proposed; no business implementation |
| Fulfillment | Ship confirmation | [ship-confirmation.md](fulfillment/ship-confirmation.md) | Proposed; no business implementation |

Proposed relationship: checkout establishes tax and payment eligibility;
fulfillment records shipment of an eligible order. Ordering, ownership, and
handoff contracts remain unconfirmed. No order model, commerce API, persistence,
provider integration, or domain event exists in the current source.

## Verified shared implementation

Paths below are relative to the repository root.

| Code | Responsibility |
| --- | --- |
| `src/main/java/com/innovation/merkle/MerkleTree.java` | Public contract for comparison, reconstruction, root access, and printing |
| `src/main/java/com/innovation/merkle/MemoryBasedMerkleTree.java` | Builder, input validation, sorting, serialization, SHA-256 tree construction, recursive comparison, and printing |
| `src/main/java/com/innovation/model/MerkleNode.java` | Hash bytes and left/right child references |
| `src/main/java/com/innovation/model/MerkleTreeException.java` | Tree validation exception |
| `src/main/java/com/innovation/util/MerkleTreeUtil.java` | Supported input-type check and byte-array concatenation |
| `src/test/java/MemoryBasedMerkleTreeTest.java` | Existing creation, equality, inequality, and reconstruction examples |

These are shared technical primitives, not implementations of tax, payments, or
shipping. A possible future use is comparing snapshots of business records;
whether that is needed must be decided in the feature contract.

## Library behavior relevant to future integrations

- Builder construction sorts the supplied list in place. Accepted types are
  `String`, `Integer`, `Short`, `BigDecimal`, `Long`, `Double`, `Character`, and
  `Boolean`; current validation rejects custom objects even with a comparator.
- Leaves hash Java-serialized values with SHA-256. Parents hash concatenated
  child hashes. Serialization format is part of the resulting fingerprint.
- `isIdentical` compares node values and child structure recursively.
- `reconstruct` builds and returns a new root without sorting its input or
  replacing the stored root returned by `getNode`.
- Hash equality does not establish business validity, payment approval,
  shipment authenticity, or an audit trail. The library has no persistence,
  business-state transitions, or external-side-effect handling.

## Agent navigation and maintenance

1. Read this index, then the capability document matching the requested feature.
2. Separate verified behavior from proposals and unresolved decisions.
3. Follow the listed symbols into source and tests before modifying code.
4. Define missing business contracts rather than assuming they exist.
5. Update the capability document and this index when implementation changes:
   record actual entry points, models, integrations, rules, failures, and tests.

Keep code mappings repository-relative and symbol-based. Do not invent paths,
services, events, provider contracts, or implemented business rules. Replace
proposed sections with verified descriptions as capabilities become real.
