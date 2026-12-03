import 'package:flutter_test/flutter_test.dart';

import 'package:cift_ses/main.dart';

void main() {
  testWidgets('Uygulama açılır ve başlık görünür', (tester) async {
    await tester.pumpWidget(const CiftSesApp());
    expect(find.text('Çift Ses'), findsOneWidget);
  });
}
