import 'package:flutter/material.dart';

class MissingGenericState extends State<StatefulWidget> {
  final ValueNotifier<int> counter = ValueNotifier<int>(0);

  @override
  Widget build(BuildContext context) => const SizedBox.shrink();
}
