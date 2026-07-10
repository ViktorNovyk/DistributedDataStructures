package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.ds.btree.page.Header;
import com.example.ds.btree.page.InMemoryPageStore;
import com.example.ds.btree.reclaim.SnapshotRegistry;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class DelayedReuseTest {
  @Test
  void pageRetiredWhileReaderIsActiveIsNotReused() {
    BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      SnapshotRegistry registry = new SnapshotRegistry();
      BTreeStore store = store(pageStore, options, registry);
      store.put(bytes("key"), bytes("v1"));
      long oldRootPageId = pageStore.readHeader().rootPageId();

      long readerId = registry.enter();
      try {
        store.put(bytes("key"), bytes("v2"));
        Header afterFirstOverwrite = pageStore.readHeader();
        assertThat(store.pendingRetiredPages()).extracting("pageId").contains(oldRootPageId);

        store.put(bytes("key"), bytes("v3"));
        assertThat(pageStore.readHeader().rootPageId()).isNotEqualTo(oldRootPageId);
        assertThat(pageStore.readHeader().filePageCount())
            .isGreaterThanOrEqualTo(afterFirstOverwrite.filePageCount());
      } finally {
        registry.exit(readerId);
      }
    }
  }

  @Test
  void retiredPageBecomesReusableAfterReaderExitsAndNextWriterReclaims() {
    BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      SnapshotRegistry registry = new SnapshotRegistry();
      BTreeStore store = store(pageStore, options, registry);
      store.put(bytes("key"), bytes("v1"));
      long oldRootPageId = pageStore.readHeader().rootPageId();

      long readerId = registry.enter();
      store.put(bytes("key"), bytes("v2"));
      registry.exit(readerId);

      store.put(bytes("key"), bytes("v3"));

      assertThat(store.pendingRetiredPages()).isEmpty();
      assertThat(pageStore.readHeader().rootPageId()).isEqualTo(oldRootPageId);
      assertThat(store.get(bytes("key"))).isEqualTo(bytes("v3"));
    }
  }

  private static BTreeStore store(
      InMemoryPageStore pageStore, BTreeOptions options, SnapshotRegistry snapshotRegistry) {
    var nodeCodec = new com.example.ds.btree.serde.NodeCodec();
    var sizeEstimator = new com.example.ds.btree.serde.SizeEstimator();
    var pageAllocator = new com.example.ds.btree.page.PageAllocator(pageStore, options);
    var nodePages = new NodePageRepository(pageStore, options, nodeCodec);
    var splitter = new LeafNodeSplitter(options, pageAllocator, nodePages, sizeEstimator);
    var reclaimer = new com.example.ds.btree.reclaim.PageReclaimer(pageAllocator);
    return new BTreeStore(
        pageStore, options, nodeCodec, sizeEstimator, pageAllocator, splitter, reclaimer, snapshotRegistry);
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }
}
