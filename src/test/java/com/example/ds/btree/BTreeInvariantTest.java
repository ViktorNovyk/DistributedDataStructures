package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.node.Node;
import com.example.ds.btree.page.FreeListPage;
import com.example.ds.btree.page.Header;
import com.example.ds.btree.page.InMemoryPageStore;
import com.example.ds.btree.page.MMapPageStore;
import com.example.ds.btree.page.PageStore;
import com.example.ds.btree.serde.FreeListCodec;
import com.example.ds.btree.serde.NodeCodec;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BTreeInvariantTest {
  @TempDir Path tempDir;

  @Test
  void validatesTreeAfterRandomInsertsWithMultiplePageSizes() {
    for (int pageSize : List.of(128, 256, 512)) {
      BTreeOptions options = new BTreeOptions(pageSize, ByteOrder.BIG_ENDIAN, 0);
      try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
          BTreeStore store = new BTreeStore(pageStore, options)) {
        List<Integer> order = shuffledRange(40, pageSize);
        for (int number : order) {
          store.put(key(number), value(number));
        }

        assertTreeInvariants(pageStore, options);
      }
    }
  }

  @Test
  void validatesTreeAfterRandomUpserts() {
    BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      for (int i = 0; i < 40; i++) {
        store.put(key(i), value(i));
      }

      List<Integer> order = shuffledRange(40, 256);
      for (int number : order) {
        store.put(key(number), value(number + 100));
      }

      assertTreeInvariants(pageStore, options);
      for (int i = 0; i < 40; i++) {
        assertThat(store.get(key(i))).isEqualTo(value(i + 100));
      }
    }
  }

  @Test
  void validatesTreeAfterReopen() {
    BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);
    Path path = tempDir.resolve("invariants.db");

    try (BTreeStore store = new BTreeStore(new MMapPageStore(path, options), options)) {
      for (int i = 0; i < 50; i++) {
        store.put(key(i), value(i));
      }
      for (int i = 0; i < 20; i++) {
        store.put(key(i), value(i + 100));
      }
    }

    try (MMapPageStore pageStore = new MMapPageStore(path, options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      assertTreeInvariants(pageStore, options);
      for (int i = 0; i < 20; i++) {
        assertThat(store.get(key(i))).isEqualTo(value(i + 100));
      }
      for (int i = 20; i < 50; i++) {
        assertThat(store.get(key(i))).isEqualTo(value(i));
      }
    }
  }

  private static void assertTreeInvariants(PageStore pageStore, BTreeOptions options) {
    Header header = pageStore.readHeader();
    NodeCodec nodeCodec = new NodeCodec();
    InvariantState state = new InvariantState();

    traverseNode(header.rootPageId(), 0, pageStore, options, nodeCodec, state);

    assertThat(state.leafDepths).hasSize(1);
    assertThat(state.reachableTreePages).doesNotContain(0L);

    Set<Long> freePageIds = collectFreePageIds(pageStore, options);
    assertThat(state.reachableTreePages).doesNotContainAnyElementsOf(freePageIds);
  }

  private static void traverseNode(
      long pageId,
      int depth,
      PageStore pageStore,
      BTreeOptions options,
      NodeCodec nodeCodec,
      InvariantState state) {
    assertThat(state.reachableTreePages.add(pageId)).isTrue();
    Node node = nodeCodec.decode(pageStore.readPage(pageId), options, pageId);

    switch (node) {
      case LeafNode leafNode -> {
        assertStrictlySorted(leafNode.keys());
        state.leafDepths.add(depth);
      }
      case InternalNode internalNode -> {
        assertStrictlySorted(internalNode.keys());
        assertThat(internalNode.childPageIds()).hasSize(internalNode.keyCount() + 1);
        for (long childPageId : internalNode.childPageIds()) {
          traverseNode(childPageId, depth + 1, pageStore, options, nodeCodec, state);
        }
      }
    }
  }

  private static Set<Long> collectFreePageIds(PageStore pageStore, BTreeOptions options) {
    Header header = pageStore.readHeader();
    FreeListCodec freeListCodec = new FreeListCodec();
    Set<Long> freeListPages = new HashSet<>();
    Set<Long> freePageIds = new HashSet<>();

    long freeListPageId = header.freeListHead();
    while (freeListPageId != options.nullPageId()) {
      assertThat(freeListPages.add(freeListPageId)).isTrue();
      FreeListPage freeListPage =
          freeListCodec.decode(pageStore.readPage(freeListPageId), options, freeListPageId);
      freePageIds.addAll(freeListPage.freePageIds());
      freeListPageId = freeListPage.nextPageId();
    }

    return freePageIds;
  }

  private static void assertStrictlySorted(List<byte[]> keys) {
    for (int i = 1; i < keys.size(); i++) {
      assertThat(ByteArrayComparator.INSTANCE.compare(keys.get(i - 1), keys.get(i))).isNegative();
    }
  }

  private static List<Integer> shuffledRange(int count, int seed) {
    List<Integer> values = new ArrayList<>(count);
    for (int i = 0; i < count; i++) {
      values.add(i);
    }
    Collections.shuffle(values, new Random(seed));
    return values;
  }

  private static byte[] key(int number) {
    return ("key-%03d".formatted(number)).getBytes(StandardCharsets.UTF_8);
  }

  private static byte[] value(int number) {
    return ("value-%03d".formatted(number)).getBytes(StandardCharsets.UTF_8);
  }

  private static final class InvariantState {
    private final Set<Long> reachableTreePages = new HashSet<>();
    private final Set<Integer> leafDepths = new HashSet<>();
  }
}
