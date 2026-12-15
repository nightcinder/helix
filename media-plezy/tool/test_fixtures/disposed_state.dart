import 'package:flutter/material.dart';

class DisposedState extends State<StatefulWidget> {
  final TextEditingController controller = TextEditingController();
  final ValueNotifier<int> counter = ValueNotifier<int>(0);
  final TextEditingController namedController = TextEditingController.fromValue(TextEditingValue.empty);

  @override
  void dispose() {
    controller.dispose();
    counter.dispose();
    namedController.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => const SizedBox.shrink();
}
