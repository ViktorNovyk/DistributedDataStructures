package com.example.ds.btree.serde;

import com.example.ds.btree.node.LeafNode;
import com.example.ds.btree.page.PageType;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

final class LeafNodeCodec implements TypedNodeCodec<LeafNode> {
  @Override
  public void encode(LeafNode node, ByteBuffer page) {
    page.put(PageType.LEAF.marker());
    page.putLong(node.pageId());
    page.putInt(node.keyCount());

    List<byte[]> keys = node.keys();
    List<byte[]> values = node.values();
    for (int i = 0; i < keys.size(); i++) {
      CodecBuffers.putBytes(page, keys.get(i));
      CodecBuffers.putBytes(page, values.get(i));
    }
  }

  @Override
  public LeafNode decode(ByteBuffer input, long pageId, int keyCount) {
    List<byte[]> keys = new ArrayList<>(keyCount);
    List<byte[]> values = new ArrayList<>(keyCount);

    for (int i = 0; i < keyCount; i++) {
      keys.add(CodecBuffers.readBytes(input, "leaf key"));
      values.add(CodecBuffers.readBytes(input, "leaf value"));
    }

    return new LeafNode(pageId, keys, values);
  }
}
