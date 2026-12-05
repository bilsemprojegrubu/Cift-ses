import 'package:material_ui/material_ui.dart';
import 'package:shared_preferences/shared_preferences.dart';

/// Tema ve renk seçimi. Seçim telefonda saklanır, uygulama yeniden açılınca hatırlanır.
class ThemeSettings extends ChangeNotifier {
  static const _modeKey = 'tema';
  static const _colorKey = 'renk';

  /// Seçilebilir renkler (sitedeki ile aynı sırada).
  static const colors = <String, Color>{
    'Mavi': Colors.indigo,
    'Yeşil': Colors.green,
    'Turuncu': Colors.orange,
    'Pembe': Colors.pink,
    'Mor': Colors.deepPurple,
  };

  ThemeMode _mode = ThemeMode.system;
  String _color = 'Mavi';

  ThemeMode get mode => _mode;
  String get colorName => _color;
  Color get color => colors[_color]!;

  Future<void> load() async {
    try {
      final p = await SharedPreferences.getInstance();
      _mode = ThemeMode.values.firstWhere(
        (m) => m.name == p.getString(_modeKey),
        orElse: () => ThemeMode.system,
      );
      final c = p.getString(_colorKey);
      if (c != null && colors.containsKey(c)) _color = c;
      notifyListeners();
    } catch (_) {
      // Ayar okunamazsa varsayılan tema ile devam et.
    }
  }

  Future<void> setMode(ThemeMode m) async {
    _mode = m;
    notifyListeners();
    try {
      (await SharedPreferences.getInstance()).setString(_modeKey, m.name);
    } catch (_) {}
  }

  Future<void> setColor(String name) async {
    if (!colors.containsKey(name)) return;
    _color = name;
    notifyListeners();
    try {
      (await SharedPreferences.getInstance()).setString(_colorKey, name);
    } catch (_) {}
  }
}

/// Alttan açılan tema seçme paneli.
void showThemeSheet(BuildContext context, ThemeSettings s) {
  showModalBottomSheet<void>(
    context: context,
    showDragHandle: true,
    builder: (_) => ListenableBuilder(
      listenable: s,
      builder: (context, _) => Padding(
        padding: const EdgeInsets.fromLTRB(16, 0, 16, 24),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text('Tema', style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 8),
            SegmentedButton<ThemeMode>(
              segments: const [
                ButtonSegment(value: ThemeMode.system, label: Text('Sistem'), icon: Icon(Icons.brightness_auto)),
                ButtonSegment(value: ThemeMode.light, label: Text('Açık'), icon: Icon(Icons.light_mode)),
                ButtonSegment(value: ThemeMode.dark, label: Text('Koyu'), icon: Icon(Icons.dark_mode)),
              ],
              selected: {s.mode},
              onSelectionChanged: (v) => s.setMode(v.first),
            ),
            const SizedBox(height: 16),
            Text('Renk', style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 8),
            Wrap(
              spacing: 12,
              runSpacing: 8,
              children: ThemeSettings.colors.entries.map((e) {
                final selected = e.key == s.colorName;
                return Semantics(
                  label: e.key,
                  selected: selected,
                  button: true,
                  child: InkWell(
                    customBorder: const CircleBorder(),
                    onTap: () => s.setColor(e.key),
                    child: Container(
                      width: 44,
                      height: 44,
                      decoration: BoxDecoration(
                        color: e.value,
                        shape: BoxShape.circle,
                        border: Border.all(
                          color: selected
                              ? Theme.of(context).colorScheme.onSurface
                              : Colors.transparent,
                          width: 3,
                        ),
                      ),
                      child: selected
                          ? const Icon(Icons.check, color: Colors.white)
                          : null,
                    ),
                  ),
                );
              }).toList(),
            ),
          ],
        ),
      ),
    ),
  );
}
