import 'package:flutter/material.dart';

mixin DisposedMixin on State<StatefulWidget> {
  final FocusNode focusNode = FocusNode();

  @override
  void dispose() {
    focusNode.dispose();
    super.dispose();
  }
}
