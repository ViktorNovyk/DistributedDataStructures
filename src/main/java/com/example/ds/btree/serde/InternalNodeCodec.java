package com.example.ds.btree.serde;

import com.example.ds.btree.node.InternalNode;
import com.example.ds.btree.page.PageType;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

final class InternalNodeCodec implements TypedNodeCodec<InternalNode> {
  @Override
  public void encode(InternalNode node, ByteBuffer page) {
    page.put(PageType.INTERNAL.marker());
    page.putLong(node.pageId());
    page.putInt(node.keyCount());

    for (byte[] key : node.keys()) {
      CodecBuffers.putBytes(page, key);
    }
    for (long childPageId : node.childPageIds()) {
      page.putLong(childPageId);
    }
  }

  @Override
  public InternalNode decode(ByteBuffer input, long pageId, int keyCount) {
    List<byte[]> keys = new ArrayList<>(keyCount);
    for (int i = 0; i < keyCount; i++) {
      keys.add(CodecBuffers.readBytes(input, "internal key"));
    }

    List<Long> childPageIds = new ArrayList<>(keyCount + 1);
    for (int i = 0; i < keyCount + 1; i++) {
      childPageIds.add(input.getLong());
    }

    return new InternalNode(pageId, keys, childPageIds);
  }
}
