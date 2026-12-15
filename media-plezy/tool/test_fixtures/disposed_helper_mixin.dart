import 'package:flutter/material.dart';

mixin DisposedHelperMixin on State<StatefulWidget> {
  final ScrollController scrollController = ScrollController();

  void disposeHelperResources() {
    scrollController.dispose();
  }
}
