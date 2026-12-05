import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'package:cift_ses/main.dart';
import 'package:cift_ses/theme_settings.dart';

void main() {
  testWidgets('Uygulama açılır ve başlık görünür', (tester) async {
    SharedPreferences.setMockInitialValues({});
    final s = ThemeSettings();
    await s.load();
    await tester.pumpWidget(CiftSesApp(settings: s));
    expect(find.text('Çift Ses'), findsOneWidget);
  });

  testWidgets('Tema ve renk değişir ve hatırlanır', (tester) async {
    SharedPreferences.setMockInitialValues({});
    final s = ThemeSettings();
    await s.load();
    await tester.pumpWidget(CiftSesApp(settings: s));

    await tester.tap(find.byTooltip('Tema'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Koyu'));
    await tester.pumpAndSettle();
    await tester.tap(find.bySemanticsLabel('Pembe'));
    await tester.pumpAndSettle();

    final app = tester.widget<MaterialApp>(find.byType(MaterialApp));
    expect(app.themeMode, ThemeMode.dark);
    expect(Theme.of(tester.element(find.text('Renk'))).brightness, Brightness.dark);

    // Uygulama yeniden açılmış gibi: yeni nesne kayıtlı ayarı okumalı.
    final again = ThemeSettings();
    await again.load();
    expect(again.mode, ThemeMode.dark);
    expect(again.colorName, 'Pembe');
  });
}
