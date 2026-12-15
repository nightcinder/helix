import 'package:flutter/material.dart';

class MissingNamedState extends State<StatefulWidget> {
  final TextEditingController controller = TextEditingController.fromValue(TextEditingValue.empty);

  @override
  Widget build(BuildContext context) => const SizedBox.shrink();
}
