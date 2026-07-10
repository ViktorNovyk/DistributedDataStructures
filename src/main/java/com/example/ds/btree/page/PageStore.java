package com.example.ds.btree.page;

import java.nio.ByteBuffer;

public interface PageStore extends AutoCloseable {
  int pageSize();

  Header readHeader();

  void writeHeader(Header header);

  void writeRootPageId(long rootPageId);

  ByteBuffer readPage(long pageId);

  default ByteBuffer readNodePage(long pageId) {
    return readPage(pageId);
  }

  void writePage(long pageId, ByteBuffer page);

  long pageCount();

  void ensurePageCount(long pageCount);

  void force();

  @Override
  void close();
}
