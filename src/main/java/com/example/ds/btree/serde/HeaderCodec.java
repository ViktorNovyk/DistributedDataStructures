package com.example.ds.btree.serde;

import com.example.ds.btree.BTreeException;
import com.example.ds.btree.BTreeOptions;
import com.example.ds.btree.BTreePreconditions;
import com.example.ds.btree.page.Header;
import com.example.ds.btree.page.PageType;

import java.nio.ByteBuffer;

public final class HeaderCodec {
  private static final int HEADER_SIZE_BYTES = Byte.BYTES + Long.BYTES * 3 + Integer.BYTES;

  public ByteBuffer encode(Header header, BTreeOptions options) {
    BTreePreconditions.requireNonNull(header, "header");
    BTreePreconditions.requireNonNull(options, "options");
    validatePageSize(options.pageSize());

    if (header.pageSize() != options.pageSize()) {
      throw new BTreeException(
          "Header page size "
              + header.pageSize()
              + " does not match configured page size "
              + options.pageSize());
    }

    ByteBuffer page = ByteBuffer.allocate(options.pageSize()).order(options.byteOrder());
    page.put(PageType.HEADER.marker());
    page.putLong(header.rootPageId());
    page.putLong(header.freeListHead());
    page.putLong(header.filePageCount());
    page.putInt(header.pageSize());
    // Return a full page buffer ready to be copied from byte 0, including zero-filled unused bytes.
    page.position(0);
    return page;
  }

  public Header decode(ByteBuffer page, BTreeOptions options) {
    BTreePreconditions.requireNonNull(page, "page");
    BTreePreconditions.requireNonNull(options, "options");
    validatePageSize(options.pageSize());

    ByteBuffer input = page.asReadOnlyBuffer().order(options.byteOrder());
    if (input.capacity() != options.pageSize()) {
      throw new BTreeException(
          "Header page buffer size "
              + input.capacity()
              + " does not match configured page size "
              + options.pageSize());
    }

    byte marker = input.get();
    if (marker != PageType.HEADER.marker()) {
      throw new BTreeException(
          "Expected header page marker 0x"
              + Integer.toHexString(Byte.toUnsignedInt(PageType.HEADER.marker()))
              + " but found 0x"
              + Integer.toHexString(Byte.toUnsignedInt(marker)));
    }

    long rootPageId = input.getLong();
    long freeListHead = input.getLong();
    long filePageCount = input.getLong();
    int pageSize = input.getInt();

    if (pageSize != options.pageSize()) {
      throw new BTreeException(
          "Stored page size "
              + pageSize
              + " does not match configured page size "
              + options.pageSize());
    }

    return new Header(rootPageId, freeListHead, filePageCount, pageSize);
  }

  private static void validatePageSize(int pageSize) {
    if (pageSize < HEADER_SIZE_BYTES) {
      throw new BTreeException(
          "Page size " + pageSize + " is too small for header size " + HEADER_SIZE_BYTES);
    }
  }
}
