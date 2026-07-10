package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.node.Node;
import com.example.ds.btree.page.Header;
import com.example.ds.btree.page.InMemoryPageStore;
import com.example.ds.btree.serde.NodeCodec;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class CopyOnWriteTest {
  private final BTreeOptions options = new BTreeOptions(128, ByteOrder.BIG_ENDIAN, 0);
  private final NodeCodec nodeCodec = new NodeCodec();

  @Test
  void oldRootRemainsReadableIfDirectlyTraversed() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      store.put(bytes("a"), repeatedBytes(20, 1));
      Header before = pageStore.readHeader();

      store.put(bytes("b"), repeatedBytes(20, 2));

      Header after = pageStore.readHeader();
      assertThat(after.rootPageId()).isNotEqualTo(before.rootPageId());

      LeafNode oldRoot =
          assertInstanceOf(
              LeafNode.class,
              nodeCodec.decode(pageStore.readPage(before.rootPageId()), options, before.rootPageId()));
      assertThat(oldRoot.keys()).containsExactly(bytes("a"));
      assertThat(oldRoot.values()).containsExactly(repeatedBytes(20, 1));
    }
  }

  @Test
  void putTracksOnlyCopiedRootToLeafPathAsRetired() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      createInternalRoot(store);
      Header before = pageStore.readHeader();
      InternalNode rootBefore =
          assertInstanceOf(
              InternalNode.class,
              nodeCodec.decode(pageStore.readPage(before.rootPageId()), options, before.rootPageId()));
      long oldLeftLeaf = rootBefore.childPageIds().get(0);
      long oldRightLeaf = rootBefore.childPageIds().get(1);

      store.put(bytes("a"), repeatedBytes(40, 7));

      assertThat(store.lastRetiredPageIds()).containsExactly(oldLeftLeaf, before.rootPageId());
      assertThat(store.lastRetiredPageIds()).doesNotContain(oldRightLeaf);

      Header after = pageStore.readHeader();
      InternalNode rootAfter =
          assertInstanceOf(
              InternalNode.class,
              nodeCodec.decode(pageStore.readPage(after.rootPageId()), options, after.rootPageId()));
      assertThat(rootAfter.childPageIds().get(1)).isEqualTo(oldRightLeaf);
      assertThat(rootAfter.childPageIds().get(0)).isNotEqualTo(oldLeftLeaf);
    }
  }

  @Test
  void splitTracksOldLeafAndOldRootAsRetired() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      createInternalRoot(store);
      Header before = pageStore.readHeader();
      InternalNode rootBefore =
          assertInstanceOf(
              InternalNode.class,
              nodeCodec.decode(pageStore.readPage(before.rootPageId()), options, before.rootPageId()));
      long oldRightLeaf = rootBefore.childPageIds().get(1);

      store.put(bytes("d"), repeatedBytes(40, 4));

      assertThat(store.lastRetiredPageIds()).containsExactly(oldRightLeaf, before.rootPageId());
    }
  }

  @Test
  void rootHeaderChangeHappensAfterNewRootPageIsWritten() {
    try (RecordingPageStore pageStore = new RecordingPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      pageStore.clearEvents();

      store.put(bytes("a"), repeatedBytes(20, 1));

      long newRootPageId = pageStore.readHeader().rootPageId();
      int newRootWriteIndex = pageStore.events().indexOf("writePage:" + newRootPageId);
      int rootHeaderWriteIndex = pageStore.events().indexOf("writeRootHeader:" + newRootPageId);

      assertThat(newRootWriteIndex).isNotNegative();
      assertThat(rootHeaderWriteIndex).isNotNegative();
      assertThat(newRootWriteIndex).isLessThan(rootHeaderWriteIndex);
    }
  }

  private static void createInternalRoot(BTreeStore store) {
    store.put(bytes("a"), repeatedBytes(40, 1));
    store.put(bytes("b"), repeatedBytes(40, 2));
    store.put(bytes("c"), repeatedBytes(40, 3));
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }

  private static byte[] repeatedBytes(int count, int value) {
    byte[] bytes = new byte[count];
    Arrays.fill(bytes, (byte) value);
    return bytes;
  }

  private static final class RecordingPageStore implements com.example.ds.btree.page.PageStore {
    private final InMemoryPageStore delegate;
    private final List<String> events = new ArrayList<>();
    private long currentRootPageId;

    private RecordingPageStore(BTreeOptions options) {
      this.delegate = new InMemoryPageStore(options);
      this.currentRootPageId = delegate.readHeader().rootPageId();
    }

    @Override
    public int pageSize() {
      return delegate.pageSize();
    }

    @Override
    public Header readHeader() {
      return delegate.readHeader();
    }

    @Override
    public void writeHeader(Header header) {
      if (header.rootPageId() != currentRootPageId) {
        events.add("writeRootHeader:" + header.rootPageId());
        currentRootPageId = header.rootPageId();
      } else {
        events.add("writeHeader");
      }
      delegate.writeHeader(header);
    }

    @Override
    public void writeRootPageId(long rootPageId) {
      events.add("writeRootHeader:" + rootPageId);
      currentRootPageId = rootPageId;
      delegate.writeRootPageId(rootPageId);
    }

    @Override
    public ByteBuffer readPage(long pageId) {
      return delegate.readPage(pageId);
    }

    @Override
    public void writePage(long pageId, ByteBuffer page) {
      events.add("writePage:" + pageId);
      delegate.writePage(pageId, page);
    }

    @Override
    public long pageCount() {
      return delegate.pageCount();
    }

    @Override
    public void ensurePageCount(long pageCount) {
      delegate.ensurePageCount(pageCount);
    }

    @Override
    public void force() {
      delegate.force();
    }

    @Override
    public void close() {
      delegate.close();
    }

    private List<String> events() {
      return events;
    }

    private void clearEvents() {
      events.clear();
    }
  }
}
