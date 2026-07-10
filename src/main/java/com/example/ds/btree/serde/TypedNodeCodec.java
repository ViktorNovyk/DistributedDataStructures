package com.example.ds.btree.serde;

import com.example.ds.btree.node.Node;
import java.nio.ByteBuffer;

interface TypedNodeCodec<T extends Node> {
  void encode(T node, ByteBuffer page);

  T decode(ByteBuffer input, long pageId, int keyCount);
}
