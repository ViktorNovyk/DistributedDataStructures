package com.example.ds.btree.page;

import com.example.ds.btree.BTreeException;
import com.example.ds.btree.BTreeOptions;
import com.example.ds.btree.BTreePreconditions;
import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.serde.HeaderCodec;
import com.example.ds.btree.serde.NodeCodec;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

public final class MMapPageStore implements PageStore {
  private static final long HEADER_PAGE_ID = 0L;
  private static final long INITIAL_ROOT_PAGE_ID = 1L;
  private static final long INITIAL_PAGE_COUNT = 2L;

  private final Path path;
  private final BTreeOptions options;
  private final HeaderCodec headerCodec;
  private final NodeCodec nodeCodec;
  private final FileChannel channel;
  // Node readers snapshot this volatile mapping and copy page bytes without taking the metadata
  // monitor. Writers publish a new mapping after remap before publishing any root that needs it.
  private volatile MappedByteBuffer mappedBuffer;
  private volatile boolean closed;

  public MMapPageStore(Path path, BTreeOptions options) {
    this(path, options, new HeaderCodec(), new NodeCodec());
  }

  MMapPageStore(Path path, BTreeOptions options, HeaderCodec headerCodec, NodeCodec nodeCodec) {
    this.path = BTreePreconditions.requireNonNull(path, "path");
    this.options = BTreePreconditions.requireNonNull(options, "options");
    this.headerCodec = BTreePreconditions.requireNonNull(headerCodec, "headerCodec");
    this.nodeCodec = BTreePreconditions.requireNonNull(nodeCodec, "nodeCodec");

    try {
      Path parent = path.getParent();
      if (parent != null) {
        Files.createDirectories(parent);
      }
      this.channel =
          FileChannel.open(
              path,
              StandardOpenOption.CREATE,
              StandardOpenOption.READ,
              StandardOpenOption.WRITE);
      if (channel.size() == 0) {
        initializeNewFile();
      } else {
        openExistingFile();
      }
    } catch (IOException e) {
      throw new BTreeException("Failed to open mmap page store " + path, e);
    }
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
  public synchronized ByteBuffer readPage(long pageId) {
    checkOpen();
    validateExistingPageId(pageId);

    return copyPage(mappedBuffer, pageId);
  }

  @Override
  public ByteBuffer readNodePage(long pageId) {
    checkOpen();
    // Snapshot the mapping first. If a writer remaps concurrently, this read still uses a stable
    // mapping image that is large enough for any root/page ids published before the snapshot.
    MappedByteBuffer snapshot = mappedBuffer;
    validateMappedPageId(pageId, snapshot.capacity() / options.pageSize());
    return copyPage(snapshot, pageId);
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
    validateExistingPageId(pageId);

    ByteBuffer source = page.asReadOnlyBuffer();
    source.position(0);
    MappedByteBuffer destination = mappedBuffer.duplicate();
    destination.position(pageOffset(pageId));
    destination.put(source);
  }

  @Override
  public synchronized long pageCount() {
    checkOpen();
    return currentPageCount();
  }

  @Override
  public synchronized void ensurePageCount(long pageCount) {
    checkOpen();
    BTreePreconditions.requireNonNegative(pageCount, "pageCount");
    if (pageCount <= currentPageCount()) {
      return;
    }

    try {
      extendFile(pageCount);
      remap();
    } catch (IOException e) {
      throw new BTreeException("Failed to extend mmap page store " + path, e);
    }
  }

  @Override
  public synchronized void force() {
    checkOpen();
    mappedBuffer.force();
    try {
      channel.force(true);
    } catch (IOException e) {
      throw new BTreeException("Failed to force mmap page store " + path, e);
    }
  }

  @Override
  public synchronized void close() {
    if (closed) {
      return;
    }
    try {
      if (mappedBuffer != null) {
        mappedBuffer.force();
      }
      channel.close();
    } catch (IOException e) {
      throw new BTreeException("Failed to close mmap page store " + path, e);
    } finally {
      closed = true;
    }
  }

  private void initializeNewFile() throws IOException {
    extendFile(INITIAL_PAGE_COUNT);
    remap();
    writeHeader(new Header(INITIAL_ROOT_PAGE_ID, options.nullPageId(), INITIAL_PAGE_COUNT, pageSize()));
    writePage(
        INITIAL_ROOT_PAGE_ID,
        nodeCodec.encode(new LeafNode(INITIAL_ROOT_PAGE_ID, List.of(), List.of()), options));
    force();
  }

  private void openExistingFile() throws IOException {
    if (channel.size() % pageSize() != 0) {
      throw new BTreeException(
          "File size " + channel.size() + " is not aligned to page size " + pageSize());
    }
    remap();
    Header header = readHeader();
    if (header.pageSize() != pageSize()) {
      throw new BTreeException(
          "Stored page size "
              + header.pageSize()
              + " does not match configured page size "
              + pageSize());
    }
    if (header.filePageCount() != currentPageCount()) {
      throw new BTreeException(
          "Header file page count "
              + header.filePageCount()
              + " does not match actual page count "
              + currentPageCount());
    }
  }

  private void extendFile(long pageCount) throws IOException {
    long newSize = Math.multiplyExact(pageCount, (long) pageSize());
    if (newSize == 0) {
      return;
    }
    channel.position(newSize - 1);
    writeFully(ByteBuffer.wrap(new byte[] {0}));
  }

  private void writeFully(ByteBuffer buffer) throws IOException {
    while (buffer.hasRemaining()) {
      int written = channel.write(buffer);
      if (written < 0) {
        throw new EOFException("Failed to extend mmap page store " + path);
      }
      if (written == 0) {
        throw new IOException("Failed to make progress while extending mmap page store " + path);
      }
    }
  }

  private void remap() throws IOException {
    long size = channel.size();
    if (size == 0) {
      throw new BTreeException("Cannot map an empty page store");
    }
    mappedBuffer = channel.map(FileChannel.MapMode.READ_WRITE, 0, size);
    mappedBuffer.order(options.byteOrder());
  }

  private long currentPageCount() {
    try {
      return channel.size() / pageSize();
    } catch (IOException e) {
      throw new BTreeException("Failed to read mmap page store size " + path, e);
    }
  }

  private void validateExistingPageId(long pageId) {
    BTreePreconditions.requireNonNegative(pageId, "pageId");
    long pageCount = currentPageCount();
    if (pageId >= pageCount) {
      throw new BTreeException(
          "Page id " + pageId + " is outside current page count " + pageCount);
    }
    pageOffset(pageId);
  }

  private void validateMappedPageId(long pageId, long pageCount) {
    BTreePreconditions.requireNonNegative(pageId, "pageId");
    if (pageId >= pageCount) {
      throw new BTreeException(
          "Page id " + pageId + " is outside current mapped page count " + pageCount);
    }
    pageOffset(pageId);
  }

  private ByteBuffer copyPage(MappedByteBuffer buffer, long pageId) {
    // Always copy into heap memory before decoding so callers never decode directly from mutable
    // mmap storage while a writer may be updating unrelated pages.
    ByteBuffer source = buffer.asReadOnlyBuffer().order(options.byteOrder());
    source.position(pageOffset(pageId));
    byte[] bytes = new byte[options.pageSize()];
    source.get(bytes);
    return ByteBuffer.wrap(bytes).order(options.byteOrder());
  }

  private int pageOffset(long pageId) {
    long offset = Math.multiplyExact(pageId, (long) options.pageSize());
    if (offset > Integer.MAX_VALUE) {
      throw new BTreeException("MMap page offset exceeds supported buffer size: " + offset);
    }
    return (int) offset;
  }

  private void checkOpen() {
    if (closed) {
      throw new BTreeException("Page store is closed");
    }
  }
}
