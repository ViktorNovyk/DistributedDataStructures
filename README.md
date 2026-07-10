# Persistent Copy-on-Write B+ Tree

## 1. Prerequisites

- JDK 25.
- A POSIX-compatible shell such as `bash` or `zsh`.
- `curl` for demo data loading and manual API checks.
- Available local port `8080`, unless the Spring Boot port is changed.
- Write access to `target/`, where the mmap debug database is created.

The repository includes the Maven wrapper, so a separate Maven installation is not required:

```bash
./mvnw --version
java --version
```

Extra tools are needed only for deterministic shuffled demo loading:

| Loading mode | Extra tools required |
| --- | --- |
| `scripts/load-demo-data.sh` | none beyond shell and `curl` |
| `scripts/load-demo-data.sh --large` | none beyond shell and `curl` |
| `scripts/load-demo-data.sh --multi-internal` | none beyond shell and `curl` |
| `scripts/load-demo-data.sh --multi-internal --shuffle` | `mktemp`, `cksum`, `awk`, `sort` |

## 2. Quick Verification Path

Start the debug application:
```bash
./mvnw spring-boot:run
```

Open the UI:
```text
http://localhost:8080
```

Load data from a second terminal:
```bash
scripts/load-demo-data.sh --multi-internal
```

For a deterministic shuffled demo:
```bash
scripts/load-demo-data.sh --multi-internal --shuffle --seed 42
```

Reset the persisted tree:
```bash
rm -f target/btree-debug.db
```

Then restart the application. On startup, `MMapPageStore` recreates the file with a header page and
an empty leaf root.

## 3. Running and Using the Demo

The UI can insert keys, read keys, refresh the current snapshot, and visualize:

- the current root page;
- leaf and internal B+ tree pages;
- tree edges between internal nodes and children;
- free-list pages and reusable pages;
- page-level metadata exposed by the debug snapshot.

The debug mmap file is configured in `src/main/resources/application.properties`:

```properties
btree.debug.path=target/btree-debug.db
btree.debug.page-size=256
```

Useful endpoints:

| Endpoint | Purpose |
| --- | --- |
| `POST /api/btree/put` | Insert or overwrite a key-value pair. |
| `GET /api/btree/get?key=...` | Read one key. |
| `GET /api/btree/snapshot` | Return the current page/tree snapshot used by the UI. |

Manual insert example:

```bash
curl -X POST http://localhost:8080/api/btree/put \
  -H 'Content-Type: application/json' \
  --data '{"key":"demo:key","value":"hello from curl"}'
```

## 4. Overview

The project implements a persistent ordered `byte[] -> byte[]` key-value store backed by a
copy-on-write B+ tree.

The public tree API is:

- `put(byte[] key, byte[] value)`;
- `get(byte[] key)`.

The implementation follows the assignment model:

- values are stored only in leaves;
- internal nodes store separator keys and child page ids;
- keys are ordered lexicographically;
- node entries are searched with binary search;
- inserts may split leaves and internal nodes;
- root splits grow the tree height;
- writes use copy-on-write path copying;
- storage uses fixed-size pages and a memory-mapped backend;
- old pages are reclaimed only when active readers can no longer reference them.

## 5. Requirement Mapping

| Requirement area | Implementation |
| --- | --- |
| B+ tree with values only in leaves | `LeafNode`, `InternalNode`, `BTreeSearch` |
| `put` and `get` API | `BTreeStore` |
| Sorted entries and binary search | `BTreeSearch`, `ByteArrayComparator` |
| Leaf and internal splitting | `LeafNodeSplitter`, `InternalNodeSplitter` |
| Copy-on-write path copying | `CopyOnWriteInserter` |
| Atomic root publication | `CopyOnWriteRootManager` |
| Fixed-size page storage | `PageStore`, `MMapPageStore`, `InMemoryPageStore` |
| Deterministic binary page format | `HeaderCodec`, `NodeCodec`, `FreeListCodec` |
| Open-or-create persistence | `MMapPageStore` |
| Free-page reuse | `PageAllocator`, `FreeListPage`, `FreeListCodec` |
| Safe delayed reclamation | `SnapshotRegistry`, `PageReclaimer`, `RetiredPage` |
| Concurrent reads and serialized writes | `BTreeStore`, `ReentrantLock`, `SnapshotRegistry` |

## 6. Main Files to Inspect

| File | Why it matters |
| --- | --- |
| [BTreeStore.java](../src/main/java/com/example/ds/btree/BTreeStore.java) | Public API, reader registration, writer lock, write coordination. |
| [CopyOnWriteInserter.java](../src/main/java/com/example/ds/btree/CopyOnWriteInserter.java) | Recursive insert, path copying, split propagation. |
| [CopyOnWriteRootManager.java](../src/main/java/com/example/ds/btree/CopyOnWriteRootManager.java) | Root publication, commit ordering, page retirement. |
| [LeafNode.java](../src/main/java/com/example/ds/btree/node/LeafNode.java) | Leaf node value object. |
| [InternalNode.java](../src/main/java/com/example/ds/btree/node/InternalNode.java) | Internal routing node value object. |
| [NodeCodec.java](../src/main/java/com/example/ds/btree/serde/NodeCodec.java) | Dispatches binary node serialization/deserialization. |
| [MMapPageStore.java](../src/main/java/com/example/ds/btree/page/MMapPageStore.java) | Persistent memory-mapped page backend. |
| [PageAllocator.java](../src/main/java/com/example/ds/btree/page/PageAllocator.java) | Page allocation and free-list reuse. |
| [PageReclaimer.java](../src/main/java/com/example/ds/btree/reclaim/PageReclaimer.java) | Delayed release of retired pages. |
| [SnapshotRegistry.java](../src/main/java/com/example/ds/btree/reclaim/SnapshotRegistry.java) | Active reader epoch tracking. |

## 7. High-Level Architecture

```mermaid
flowchart TB
    Client[Client code]

    subgraph Entry["Public entry point"]
        Store[BTreeStore]
        SnapshotRegistry[SnapshotRegistry]
    end

    subgraph ReadPath["Read path"]
        ReadFlow[Snapshot read traversal]
        Search[BTreeSearch]
    end

    subgraph WriteSide["Write path and page reuse"]
        subgraph WritePath["Write path"]
            WriteFlow[Serialized copy-on-write update]
            WriterLock[Writer lock]
            Inserter[CopyOnWriteInserter]
            LeafSplitter[LeafNodeSplitter]
            InternalSplitter[InternalNodeSplitter]
            RootManager[CopyOnWriteRootManager]
        end

        subgraph Reuse["Space reuse"]
            PageAllocator[PageAllocator]
            PageReclaimer[PageReclaimer]
            FreeList[Free-list pages]
        end
    end

    subgraph DataSide["Storage and node model"]
        direction LR

        subgraph Storage["Page access and persistence"]
            Repository[NodePageRepository]
            NodeCodec[NodeCodec]
            PageStore[PageStore]
            MMapPageStore[MMapPageStore]
            InMemoryPageStore[InMemoryPageStore]
        end

        subgraph Nodes["Logical node values"]
            LeafNode[LeafNode]
            InternalNode[InternalNode]
            SplitResult[SplitResult]
        end
    end

    subgraph Legend["Edge color legend"]
        ReadLegend[Read path]
        WriteLegend[Write and tree update]
        PersistenceLegend[Page persistence]
        ReuseLegend[Retirement and reuse]
    end

    Client -->|put/get| Store

    Store -->|get| ReadFlow
    ReadFlow -->|enter/exit epoch| SnapshotRegistry
    ReadFlow -->|choose child/key index| Search
    ReadFlow -->|load committed pages| Repository

    Store -->|put| WriteFlow
    WriteFlow -->|single writer| WriterLock
    WriteFlow -->|path-copy insert| Inserter

    Inserter -->|split if oversized| LeafSplitter
    Inserter -->|split if oversized| InternalSplitter
    Inserter -->|commit result| RootManager
    Inserter -->|allocate pages| PageAllocator
    Inserter -->|write nodes| Repository

    RootManager -->|root id last| PageStore
    RootManager -->|retire old pages| PageReclaimer
    RootManager -->|advance epoch| SnapshotRegistry

    Repository -->|encode/decode| NodeCodec
    Repository -->|read/write pages| PageStore
    PageStore --> MMapPageStore
    PageStore --> InMemoryPageStore

    PageReclaimer -->|safe pages| PageAllocator
    PageAllocator -->|reuse before grow| FreeList

    ReadLegend -->|blue| ReadLegend
    WriteLegend -->|green| WriteLegend
    PersistenceLegend -->|purple| PersistenceLegend
    ReuseLegend -->|red| ReuseLegend

    classDef api fill:#e8f3ff,stroke:#2563eb,color:#0f172a
    classDef algorithm fill:#eefcf3,stroke:#16a34a,color:#0f172a
    classDef persistence fill:#f5f3ff,stroke:#7c3aed,color:#0f172a
    classDef reuse fill:#fef2f2,stroke:#dc2626,color:#0f172a
    classDef node fill:#fff7ed,stroke:#ea580c,color:#0f172a
    classDef legend fill:#ffffff,stroke:#94a3b8,color:#0f172a

    class Store,SnapshotRegistry,ReadFlow,Search api
    class WriteFlow,WriterLock,Inserter,LeafSplitter,InternalSplitter,RootManager algorithm
    class Repository,NodeCodec,PageStore,MMapPageStore,InMemoryPageStore persistence
    class PageAllocator,PageReclaimer,FreeList reuse
    class LeafNode,InternalNode,SplitResult node
    class ReadLegend,WriteLegend,PersistenceLegend,ReuseLegend legend

    linkStyle 0 stroke:#0f172a,stroke-width:2px
    linkStyle 1,2,3,4,21 stroke:#2563eb,stroke-width:2px
    linkStyle 5,6,7,8,9,10,11,22 stroke:#16a34a,stroke-width:2px
    linkStyle 12,15,16,17,18,23 stroke:#7c3aed,stroke-width:2px
    linkStyle 13,14,19,20,24 stroke:#dc2626,stroke-width:2px
```

## 8. Core Correctness Idea

The committed tree version is selected by the root page id. Writers create new pages first, then
publish the new root page id. Readers start from one root and traverse immutable committed pages, so
they see either the old tree or the new tree, never a partially updated mix.

This gives three useful properties:

- readers do not wait for writer progress during normal traversal;
- writers can update the tree with `O(tree height)` copied pages;
- old pages can be reclaimed later without corrupting active readers.

## 9. Copy-on-Write Insert Path

```mermaid
sequenceDiagram
    participant Client
    participant Store as BTreeStore
    participant Inserter as CopyOnWriteInserter
    participant Allocator as PageAllocator
    participant Repo as NodePageRepository
    participant Root as CopyOnWriteRootManager
    participant Reclaimer as PageReclaimer

    Client->>Store: put(key, value)
    Store->>Store: acquire writer lock
    Store->>Reclaimer: reclaim pages safe for reuse
    Store->>Inserter: insert(root, key, value)
    Inserter->>Repo: read nodes along path
    Inserter->>Allocator: allocate new pages
    Inserter->>Repo: write copied or split nodes
    Inserter-->>Store: new root page or split result
    Store->>Root: commit(insertResult)
    Root->>Root: publish root page id last
    Root->>Reclaimer: retire old path pages
    Store->>Store: release writer lock
```

Insert behavior:

1. `BTreeStore.put` copies the input key and value.
2. Writers are serialized by a `ReentrantLock`.
3. `CopyOnWriteInserter` descends to the target leaf.
4. The leaf is edited in memory as insert or upsert.
5. If the edited node fits, it is written to a new page.
6. If it does not fit, a splitter creates new left/right pages and a separator key.
7. Parent nodes are copied with updated child pointers or split separators.
8. The new version becomes visible only when the root page id is published.

## 10. Page Storage and Serialization

The file is divided into fixed-size pages. Page `0` is the header page.

| Page type | Marker | Purpose |
| --- | --- | --- |
| Header | `0x2A` | Stores root page id, free-list head, file page count, and page size. |
| Leaf node | `0x01` | Stores sorted key-value entries. |
| Internal node | `0x02` | Stores separator keys and child page ids. |
| Free-list page | `0x03` | Stores reusable page ids. |

Codec responsibilities:

- `HeaderCodec` handles the header page.
- `LeafNodeCodec` handles leaf pages.
- `InternalNodeCodec` handles internal pages.
- `FreeListCodec` handles free-list pages.
- `NodeCodec` dispatches between leaf and internal node codecs based on the page marker.
- `SizeEstimator` checks serialized size before writing and while choosing split points.

## 11. Space Reuse and Reclamation

Copy-on-write makes old pages unreachable from the newest root, but they may still be visible to
readers that started before the commit. Therefore, old pages first become retired pages. They are
released to the free list only after `SnapshotRegistry` shows that no active reader can still
reference their epoch.

```mermaid
flowchart LR
    A[1. Writer publishes new root] --> B[2. Old path pages become retired]
    B --> C[3. Retired pages wait with retireEpoch]
    C --> D{4. Any reader still active from old epoch?}
    D -->|yes| C
    D -->|no| E[5. PageReclaimer releases pages]
    E --> F[6. PageAllocator stores ids in free list]
    F --> G[7. Future writes reuse free pages]
```

| Step | Responsible class |
| --- | --- |
| Publish new root | `CopyOnWriteRootManager` |
| Retire old pages | `CopyOnWriteRootManager`, `RetiredPage` |
| Track active readers | `SnapshotRegistry` |
| Check safe epoch | `PageReclaimer` |
| Store reusable ids | `PageAllocator`, `FreeListPage` |
| Reuse pages | `PageAllocator` |

## 12. Correctness Invariants

- Leaf keys are sorted.
- Leaf key count equals value count.
- Internal keys are sorted.
- Internal child count equals key count plus one.
- Each serialized node fits into exactly one configured page.
- The root page id always points to a complete committed tree.
- Committed node pages are not overwritten in place.
- A retired page is not reused while an active reader could still reference it.
- Missing keys return `null`.
- Upserts replace only the value for the matching key.

## 13. Testing Strategy

Run all tests:

```bash
./mvnw test
```

| Area | Tests |
| --- | --- |
| Node values | [LeafNodeTest](../src/test/java/com/example/ds/btree/node/LeafNodeTest.java), [InternalNodeTest](../src/test/java/com/example/ds/btree/node/InternalNodeTest.java), [SplitResultTest](../src/test/java/com/example/ds/btree/node/SplitResultTest.java) |
| Serialization | [HeaderCodecTest](../src/test/java/com/example/ds/btree/serde/HeaderCodecTest.java), [NodeCodecTest](../src/test/java/com/example/ds/btree/serde/NodeCodecTest.java), [FreeListCodecTest](../src/test/java/com/example/ds/btree/serde/FreeListCodecTest.java), [SizeEstimatorTest](../src/test/java/com/example/ds/btree/serde/SizeEstimatorTest.java) |
| Basic tree behavior | [BTreeSimplePutTest](../src/test/java/com/example/ds/btree/BTreeSimplePutTest.java), [BTreeGetTest](../src/test/java/com/example/ds/btree/BTreeGetTest.java) |
| Copy-on-write and upsert | [CopyOnWriteTest](../src/test/java/com/example/ds/btree/CopyOnWriteTest.java), [CopyOnWriteInserterTest](../src/test/java/com/example/ds/btree/CopyOnWriteInserterTest.java), [CopyOnWriteRootManagerTest](../src/test/java/com/example/ds/btree/CopyOnWriteRootManagerTest.java) |
| Splits and growth | [BTreeLeafSplitTest](../src/test/java/com/example/ds/btree/BTreeLeafSplitTest.java), [BTreeInternalSplitTest](../src/test/java/com/example/ds/btree/BTreeInternalSplitTest.java), [BTreeInternalInsertTest](../src/test/java/com/example/ds/btree/BTreeInternalInsertTest.java), [InternalNodeSplitterTest](../src/test/java/com/example/ds/btree/InternalNodeSplitterTest.java) |
| Invariants and search | [BTreeInvariantTest](../src/test/java/com/example/ds/btree/BTreeInvariantTest.java), [BTreeSearchTest](../src/test/java/com/example/ds/btree/BTreeSearchTest.java), [ByteArrayComparatorTest](../src/test/java/com/example/ds/btree/ByteArrayComparatorTest.java) |
| Page storage and allocation | [InMemoryPageStoreTest](../src/test/java/com/example/ds/btree/page/InMemoryPageStoreTest.java), [MMapPageStoreTest](../src/test/java/com/example/ds/btree/page/MMapPageStoreTest.java), [PageAllocatorTest](../src/test/java/com/example/ds/btree/page/PageAllocatorTest.java), [FreeListPageTest](../src/test/java/com/example/ds/btree/page/FreeListPageTest.java), [HeaderTest](../src/test/java/com/example/ds/btree/page/HeaderTest.java), [PageTypeTest](../src/test/java/com/example/ds/btree/page/PageTypeTest.java) |
| Persistence | [BTreePersistenceTest](../src/test/java/com/example/ds/btree/BTreePersistenceTest.java) |
| Concurrency | [BTreeConcurrencyTest](../src/test/java/com/example/ds/btree/BTreeConcurrencyTest.java), [BTreeMMapConcurrencyTest](../src/test/java/com/example/ds/btree/BTreeMMapConcurrencyTest.java) |
| Reclamation and bounded file growth | [SnapshotRegistryTest](../src/test/java/com/example/ds/btree/reclaim/SnapshotRegistryTest.java), [PageReclaimerTest](../src/test/java/com/example/ds/btree/reclaim/PageReclaimerTest.java), [RetiredPageTest](../src/test/java/com/example/ds/btree/reclaim/RetiredPageTest.java), [BTreeSpaceReuseTest](../src/test/java/com/example/ds/btree/BTreeSpaceReuseTest.java), [BTreePageReclaimerIntegrationTest](../src/test/java/com/example/ds/btree/BTreePageReclaimerIntegrationTest.java), [DelayedReuseTest](../src/test/java/com/example/ds/btree/DelayedReuseTest.java) |
