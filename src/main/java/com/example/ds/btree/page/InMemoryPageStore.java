package com.example.ds.btree.page;

import com.example.ds.btree.BTreeException;
import com.example.ds.btree.BTreeOptions;
import com.example.ds.btree.BTreePreconditions;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.serde.HeaderCodec;
import com.example.ds.btree.serde.NodeCodec;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;

public final class InMemoryPageStore implements PageStore {
  private static final long HEADER_PAGE_ID = 0L;
  private static final long INITIAL_ROOT_PAGE_ID = 1L;
  private static final long INITIAL_PAGE_COUNT = 2L;

  private final BTreeOptions options;
  private final HeaderCodec headerCodec;
  // Node reads are allowed to run while a writer holds the store monitor. The table reference is
  // swapped on resize, and each slot is atomically replaced with a fully copied page image.
  private volatile AtomicReferenceArray<byte[]> pages = new AtomicReferenceArray<>(0);
  private volatile boolean closed;

  public InMemoryPageStore(BTreeOptions options) {
    this(options, new HeaderCodec(), new NodeCodec());
  }

  InMemoryPageStore(BTreeOptions options, HeaderCodec headerCodec, NodeCodec nodeCodec) {
    this.options = BTreePreconditions.requireNonNull(options, "options");
    this.headerCodec = BTreePreconditions.requireNonNull(headerCodec, "headerCodec");

    ensurePageCount(INITIAL_PAGE_COUNT);
    writeHeader(new Header(INITIAL_ROOT_PAGE_ID, options.nullPageId(), INITIAL_PAGE_COUNT, pageSize()));
    writePage(
        INITIAL_ROOT_PAGE_ID,
        nodeCodec.encode(new LeafNode(INITIAL_ROOT_PAGE_ID, List.of(), List.of()), options));
  }

  @Override
  public synchronized int pageSize() {
    return options.pageSize();
  }

  @Override
  public synchronized Header readHeader() {
    checkOpen();
    return headerCodec.decode(readPage(HEADER_PAGE_ID), options);
  }

  @Override
  public synchronized void writeHeader(Header header) {
    checkOpen();
    writePage(HEADER_PAGE_ID, headerCodec.encode(header, options));
  }

  @Override
  public synchronized void writeRootPageId(long rootPageId) {
    Header header = readHeader();
    writeHeader(new Header(rootPageId, header.freeListHead(), header.filePageCount(), header.pageSize()));
  }

  @Override
  public ByteBuffer readPage(long pageId) {
    return readNodePage(pageId);
  }

  @Override
  public ByteBuffer readNodePage(long pageId) {
    checkOpen();
    // Snapshot the table before validating the id so concurrent extensions do not require readers
    // to acquire the writer monitor. The returned buffer still gets its own defensive page copy.
    AtomicReferenceArray<byte[]> snapshot = pages;
    int index = pageIndex(pageId, snapshot);
    return ByteBuffer.wrap(Arrays.copyOf(snapshot.get(index), options.pageSize()))
        .order(options.byteOrder());
  }

  @Override
  public synchronized void writePage(long pageId, ByteBuffer page) {
    checkOpen();
    BTreePreconditions.requireNonNull(page, "page");
    if (page.capacity() != pageSize()) {
      throw new BTreeException(
          "Page buffer size "
              + page.capacity()
              + " does not match configured page size "
              + pageSize());
    }

    int index = pageIndex(pageId, pages);
    ByteBuffer source = page.asReadOnlyBuffer();
    source.position(0);
    byte[] bytes = new byte[pageSize()];
    source.get(bytes);
    // Publish the complete page image in one slot update; readers never observe this byte[] being
    // mutated after publication.
    pages.set(index, bytes);
  }

  @Override
  public synchronized long pageCount() {
    checkOpen();
    return pages.length();
  }

  @Override
  public synchronized void ensurePageCount(long pageCount) {
    checkOpen();
    BTreePreconditions.requireNonNegative(pageCount, "pageCount");
    if (pageCount <= pages.length()) {
      return;
    }
    if (pageCount > Integer.MAX_VALUE) {
      throw new BTreeException("In-memory page count exceeds supported size: " + pageCount);
    }

    AtomicReferenceArray<byte[]> expanded = new AtomicReferenceArray<>((int) pageCount);
    // Resize by publishing a new table after all existing page references have been copied, so
    // readers using the previous table snapshot can continue without blocking.
    for (int i = 0; i < pages.length(); i++) {
      expanded.set(i, pages.get(i));
    }
    for (int i = pages.length(); i < pageCount; i++) {
      expanded.set(i, new byte[pageSize()]);
    }
    pages = expanded;
  }

  @Override
  public synchronized void force() {
    checkOpen();
  }

  @Override
  public synchronized void close() {
    closed = true;
  }

  private int pageIndex(long pageId, AtomicReferenceArray<byte[]> pageTable) {
    BTreePreconditions.requireNonNegative(pageId, "pageId");
    if (pageId >= pageTable.length()) {
      throw new BTreeException(
          "Page id " + pageId + " is outside current page count " + pageTable.length());
    }

    return (int) pageId;
  }

  private void checkOpen() {
    if (closed) {
      throw new BTreeException("Page store is closed");
    }
  }
}
