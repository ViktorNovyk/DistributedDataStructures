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
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MMapPageStoreTest {
  @TempDir Path tempDir;

  private final BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);
  private final NodeCodec nodeCodec = new NodeCodec();

  @Test
  void createsNewFileAndInitializesHeaderAndRoot() throws Exception {
    Path path = tempDir.resolve("store.db");

    try (MMapPageStore store = new MMapPageStore(path, options)) {
      Header header = store.readHeader();

      assertThat(header.rootPageId()).isEqualTo(1);
      assertThat(header.freeListHead()).isZero();
      assertThat(header.filePageCount()).isEqualTo(2);
      assertThat(header.pageSize()).isEqualTo(options.pageSize());
      assertThat(store.pageCount()).isEqualTo(2);

      Node root = nodeCodec.decode(store.readPage(header.rootPageId()), options, header.rootPageId());
      LeafNode rootLeaf = assertInstanceOf(LeafNode.class, root);
      assertThat(rootLeaf.keys()).isEmpty();
    }

    assertThat(Files.size(path)).isEqualTo(2L * options.pageSize());
  }

  @Test
  void writesAndReadsPage() {
    Path path = tempDir.resolve("store.db");

    try (MMapPageStore store = new MMapPageStore(path, options)) {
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
  void extendsAndRemapsFile() throws Exception {
    Path path = tempDir.resolve("store.db");

    try (MMapPageStore store = new MMapPageStore(path, options)) {
      store.ensurePageCount(5);

      assertThat(store.pageCount()).isEqualTo(5);
      assertDoesNotThrow(() -> store.readPage(4));
    }

    assertThat(Files.size(path)).isEqualTo(5L * options.pageSize());
  }

  @Test
  void reopensExistingFile() {
    Path path = tempDir.resolve("store.db");

    try (MMapPageStore store = new MMapPageStore(path, options)) {
      store.ensurePageCount(3);
      store.writeHeader(new Header(1, 0, 3, options.pageSize()));
      ByteBuffer page = ByteBuffer.allocate(options.pageSize()).order(options.byteOrder());
      page.put(0, PageType.FREE_LIST.marker());
      store.writePage(2, page);
      store.force();
    }

    try (MMapPageStore reopened = new MMapPageStore(path, options)) {
      assertThat(reopened.pageCount()).isEqualTo(3);
      assertThat(reopened.readHeader().filePageCount()).isEqualTo(3);
      assertThat(reopened.readPage(2).get(0)).isEqualTo(PageType.FREE_LIST.marker());
    }
  }

  @Test
  void rejectsIncompatiblePageSize() {
    Path path = tempDir.resolve("store.db");

    try (MMapPageStore ignored = new MMapPageStore(path, options)) {
      ignored.force();
    }

    BTreeOptions incompatible = new BTreeOptions(512, ByteOrder.BIG_ENDIAN, 0);

    assertThrows(BTreeException.class, () -> new MMapPageStore(path, incompatible));
  }

  @Test
  void readBuffersCannotMutateStoredPages() {
    Path path = tempDir.resolve("store.db");

    try (MMapPageStore store = new MMapPageStore(path, options)) {
      ByteBuffer firstRead = store.readPage(1);
      firstRead.put(0, PageType.INTERNAL.marker());

      assertThat(store.readPage(1).get(0)).isEqualTo(PageType.LEAF.marker());
    }
  }

  @Test
  void writePageCopiesInputBuffer() {
    Path path = tempDir.resolve("store.db");

    try (MMapPageStore store = new MMapPageStore(path, options)) {
      ByteBuffer page = ByteBuffer.allocate(options.pageSize()).order(options.byteOrder());
      page.put(0, PageType.FREE_LIST.marker());

      store.writePage(1, page);
      page.put(0, PageType.INTERNAL.marker());

      assertThat(store.readPage(1).get(0)).isEqualTo(PageType.FREE_LIST.marker());
    }
  }

  @Test
  void rejectsOperationsAfterClose() {
    Path path = tempDir.resolve("store.db");
    MMapPageStore store = new MMapPageStore(path, options);
    store.close();

    assertThrows(BTreeException.class, store::readHeader);
    assertThrows(BTreeException.class, () -> store.readPage(0));
    assertThrows(
        BTreeException.class,
        () -> store.writePage(0, ByteBuffer.allocate(options.pageSize())));
    assertThrows(BTreeException.class, store::pageCount);
    assertThrows(BTreeException.class, () -> store.ensurePageCount(3));
    assertThrows(BTreeException.class, store::force);
  }
}
