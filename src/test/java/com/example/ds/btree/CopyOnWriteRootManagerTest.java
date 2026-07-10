package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.node.SplitResult;
import com.example.ds.btree.page.Header;
import com.example.ds.btree.page.InMemoryPageStore;
import com.example.ds.btree.page.PageAllocator;
import com.example.ds.btree.page.PageStore;
import com.example.ds.btree.reclaim.PageReclaimer;
import com.example.ds.btree.reclaim.SnapshotRegistry;
import com.example.ds.btree.serde.NodeCodec;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class CopyOnWriteRootManagerTest {
  private final BTreeOptions options = new BTreeOptions(128, ByteOrder.BIG_ENDIAN, 0);
  private final NodeCodec nodeCodec = new NodeCodec();

  @Test
  void commitsReplacementByPublishingExistingReplacementPage() {
    try (RecordingPageStore pageStore = new RecordingPageStore(options)) {
      TestContext context = context(pageStore);
      long replacementPageId = 2L;
      pageStore.ensurePageCount(3);
      context.nodePages.write(
          replacementPageId, new LeafNode(replacementPageId, List.of(bytes("a")), List.of(bytes("A"))));
      pageStore.clearEvents();

      context.committer.commit(new CopyOnWriteInserter.Replaced(replacementPageId, List.of(1L)));

      assertThat(pageStore.readHeader().rootPageId()).isEqualTo(replacementPageId);
      assertThat(context.committer.currentRootPageId()).isEqualTo(replacementPageId);
      assertThat(context.committer.lastRetiredPageIds()).containsExactly(1L);
      assertThat(pageStore.events()).containsSubsequence(
          "writePage:" + replacementPageId, "writeRootHeader:" + replacementPageId);
    }
  }

  @Test
  void commitsSplitByAllocatingAndPublishingNewInternalRoot() {
    try (RecordingPageStore pageStore = new RecordingPageStore(options)) {
      TestContext context = context(pageStore);
      long leftPageId = 2L;
      long rightPageId = 3L;
      pageStore.ensurePageCount(4);
      context.nodePages.write(
          leftPageId, new LeafNode(leftPageId, List.of(bytes("a")), List.of(bytes("A"))));
      context.nodePages.write(
          rightPageId, new LeafNode(rightPageId, List.of(bytes("b")), List.of(bytes("B"))));
      pageStore.writeHeader(new Header(1L, options.nullPageId(), 4L, options.pageSize()));
      pageStore.clearEvents();

      context.committer.commit(
          new CopyOnWriteInserter.Split(
              new SplitResult(bytes("b"), leftPageId, rightPageId), List.of(1L)));

      long newRootPageId = 4L;
      assertThat(pageStore.readHeader().rootPageId()).isEqualTo(newRootPageId);
      assertThat(context.committer.currentRootPageId()).isEqualTo(newRootPageId);
      assertThat(context.committer.lastRetiredPageIds()).containsExactly(1L);
      assertThat(pageStore.events()).containsSubsequence(
          "writePage:" + newRootPageId, "writeRootHeader:" + newRootPageId);

      InternalNode newRoot =
          assertInstanceOf(InternalNode.class, context.nodePages.read(newRootPageId));
      assertThat(newRoot.keys()).containsExactly(bytes("b"));
      assertThat(newRoot.childPageIds()).containsExactly(leftPageId, rightPageId);
    }
  }

  @Test
  void retiredPagesRemainPendingWhileReaderIsActive() {
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options)) {
      TestContext context = context(pageStore);
      long replacementPageId = 2L;
      pageStore.ensurePageCount(3);
      context.nodePages.write(
          replacementPageId, new LeafNode(replacementPageId, List.of(bytes("a")), List.of(bytes("A"))));

      long readerId = context.snapshotRegistry.enter();
      try {
        context.committer.commit(new CopyOnWriteInserter.Replaced(replacementPageId, List.of(1L)));

        assertThat(context.committer.pendingRetiredPages()).extracting("pageId").containsExactly(1L);
      } finally {
        context.snapshotRegistry.exit(readerId);
      }
    }
  }

  private TestContext context(PageStore pageStore) {
    PageAllocator pageAllocator = new PageAllocator(pageStore, options);
    NodePageRepository nodePages = new NodePageRepository(pageStore, options, nodeCodec);
    PageReclaimer pageReclaimer = new PageReclaimer(pageAllocator);
    SnapshotRegistry snapshotRegistry = new SnapshotRegistry();
    CopyOnWriteRootManager rootManager =
        new CopyOnWriteRootManager(
            pageStore,
            nodePages,
            pageAllocator,
            pageReclaimer,
            snapshotRegistry,
            pageStore.readHeader().rootPageId());
    return new TestContext(nodePages, snapshotRegistry, rootManager);
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }

  private record TestContext(
      NodePageRepository nodePages,
      SnapshotRegistry snapshotRegistry,
      CopyOnWriteRootManager committer) {}

  private static final class RecordingPageStore implements PageStore {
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
