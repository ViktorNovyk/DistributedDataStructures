package com.example.ds.btree.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.ds.btree.BTreeException;
import com.example.ds.btree.BTreeOptions;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.node.Node;
import com.example.ds.btree.serde.NodeCodec;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

class InMemoryPageStoreTest {
  private final BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);
  private final NodeCodec nodeCodec = new NodeCodec();

  @Test
  void initializesHeaderAndEmptyRootLeaf() {
    try (InMemoryPageStore store = new InMemoryPageStore(options)) {
      Header header = store.readHeader();

      assertThat(header.rootPageId()).isEqualTo(1);
      assertThat(header.freeListHead()).isZero();
      assertThat(header.filePageCount()).isEqualTo(2);
      assertThat(header.pageSize()).isEqualTo(options.pageSize());
      assertThat(store.pageCount()).isEqualTo(2);

      Node root = nodeCodec.decode(store.readPage(header.rootPageId()), options, header.rootPageId());
      LeafNode rootLeaf = assertInstanceOf(LeafNode.class, root);
      assertThat(rootLeaf.keys()).isEmpty();
      assertThat(rootLeaf.values()).isEmpty();
    }
  }

  @Test
  void writesAndReadsPage() {
    try (InMemoryPageStore store = new InMemoryPageStore(options)) {
      ByteBuffer page = ByteBuffer.allocate(options.pageSize()).order(options.byteOrder());
      page.put(0, PageType.FREE_LIST.marker());

      store.writePage(1, page);

      ByteBuffer read = store.readPage(1);
      assertThat(read.get(0)).isEqualTo(PageType.FREE_LIST.marker());
      assertThat(read.capacity()).isEqualTo(options.pageSize());
      assertThat(read.position()).isZero();
    }
  }

  @Test
  void extendsPageCount() {
    try (InMemoryPageStore store = new InMemoryPageStore(options)) {
      store.ensurePageCount(5);

      assertThat(store.pageCount()).isEqualTo(5);
      assertDoesNotThrow(() -> store.readPage(4));
    }
  }

  @Test
  void rejectsInvalidPageIds() {
    try (InMemoryPageStore store = new InMemoryPageStore(options)) {
      assertThrows(IllegalArgumentException.class, () -> store.readPage(-1));
      assertThrows(BTreeException.class, () -> store.readPage(2));
      assertThrows(BTreeException.class, () -> store.writePage(2, emptyPage()));
    }
  }

  @Test
  void rejectsWrongPageBufferSize() {
    try (InMemoryPageStore store = new InMemoryPageStore(options)) {
      ByteBuffer wrongSize = ByteBuffer.allocate(128).order(options.byteOrder());

      assertThrows(BTreeException.class, () -> store.writePage(1, wrongSize));
    }
  }

  @Test
  void readBuffersCannotMutateStoredPages() {
    try (InMemoryPageStore store = new InMemoryPageStore(options)) {
      ByteBuffer firstRead = store.readPage(1);
      firstRead.put(0, PageType.INTERNAL.marker());

      ByteBuffer secondRead = store.readPage(1);

      assertThat(secondRead.get(0)).isEqualTo(PageType.LEAF.marker());
    }
  }

  @Test
  void writePageCopiesInputBuffer() {
    try (InMemoryPageStore store = new InMemoryPageStore(options)) {
      ByteBuffer page = emptyPage();
      page.put(0, PageType.FREE_LIST.marker());

      store.writePage(1, page);
      page.put(0, PageType.INTERNAL.marker());

      assertThat(store.readPage(1).get(0)).isEqualTo(PageType.FREE_LIST.marker());
    }
  }

  @Test
  void writeHeaderUpdatesHeaderPage() {
    try (InMemoryPageStore store = new InMemoryPageStore(options)) {
      store.ensurePageCount(4);
      store.writeHeader(new Header(1, 3, 4, options.pageSize()));

      Header header = store.readHeader();

      assertThat(header.rootPageId()).isEqualTo(1);
      assertThat(header.freeListHead()).isEqualTo(3);
      assertThat(header.filePageCount()).isEqualTo(4);
    }
  }

  @Test
  void rejectsOperationsAfterClose() {
    InMemoryPageStore store = new InMemoryPageStore(options);
    store.close();

    assertThrows(BTreeException.class, store::readHeader);
    assertThrows(BTreeException.class, () -> store.readPage(0));
    assertThrows(BTreeException.class, () -> store.writePage(0, emptyPage()));
    assertThrows(BTreeException.class, store::pageCount);
    assertThrows(BTreeException.class, () -> store.ensurePageCount(3));
    assertThrows(BTreeException.class, store::force);
  }

  private ByteBuffer emptyPage() {
    return ByteBuffer.allocate(options.pageSize()).order(options.byteOrder());
  }
}
