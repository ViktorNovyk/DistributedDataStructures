package com.example.ds.btree.node;

import com.example.ds.btree.page.PageType;

public sealed interface Node permits LeafNode, InternalNode {
  long pageId();

  PageType type();
}
