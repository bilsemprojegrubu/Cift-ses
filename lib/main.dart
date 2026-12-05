import 'dart:async';

import 'package:file_picker/file_picker.dart';
import 'package:material_ui/material_ui.dart';

import 'audio_service.dart';
import 'theme_settings.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  final settings = ThemeSettings();
  await settings.load();
  runApp(CiftSesApp(settings: settings));
}

class CiftSesApp extends StatelessWidget {
  final ThemeSettings settings;
  const CiftSesApp({super.key, required this.settings});

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: settings,
      builder: (context, _) => MaterialApp(
        title: 'Çift Ses',
        themeMode: settings.mode,
        theme: ThemeData(colorSchemeSeed: settings.color, useMaterial3: true),
        darkTheme: ThemeData(
          colorSchemeSeed: settings.color,
          brightness: Brightness.dark,
          useMaterial3: true,
        ),
        home: HomePage(settings: settings),
      ),
    );
  }
}

class HomePage extends StatefulWidget {
  final ThemeSettings settings;
  const HomePage({super.key, required this.settings});

  @override
  State<HomePage> createState() => _HomePageState();
}

class _HomePageState extends State<HomePage> {
  final _audio = AudioService();
  List<OutputDevice> _devices = [];
  final Set<int> _selected = {};
  String? _filePath;
  bool _playing = false;
  bool _capturing = false;
  double _level = 0;
  int _latency = -1;
  Timer? _levelTimer;
  String? _error;

  @override
  void initState() {
    super.initState();
    if (AudioService.supported) _refresh();
  }

  Future<void> _refresh() async {
    try {
      final d = await _audio.listOutputs();
      setState(() {
        _devices = d;
        _selected.removeWhere((id) => !d.any((x) => x.id == id));
        _error = null;
      });
    } catch (e) {
      setState(() => _error = '$e');
    }
  }

  Future<void> _run(Future<void> Function() action) async {
    try {
      await action();
      setState(() {
        _playing = true;
        _error = null;
      });
    } catch (e) {
      setState(() => _error = '$e');
    }
  }

  Future<void> _pickFile() async {
    final f = await FilePicker.pickFile(type: FileType.audio);
    final path = f?.path;
    if (path != null) setState(() => _filePath = path);
  }

  Future<void> _toggleCapture(List<int> ids) async {
    try {
      if (_capturing) {
        await _audio.stopCapture();
        _levelTimer?.cancel();
        setState(() {
          _capturing = false;
          _level = 0;
        });
      } else {
        await _audio.startCapture(ids);
        _levelTimer?.cancel();
        _levelTimer = Timer.periodic(const Duration(milliseconds: 500), (_) async {
          final l = await _audio.captureLevel();
          final ms = await _audio.captureLatency();
          final st = await _audio.captureStatus();
          if (!mounted) return;
          if (!st.active && st.error != null) {
            // Servis bir hatayla kapandı: gizleme, göster.
            _levelTimer?.cancel();
            setState(() {
              _capturing = false;
              _level = 0;
              _latency = -1;
              _error = 'Arka plan modu başlatılamadı: ${st.error}';
            });
            return;
          }
          setState(() {
            _level = l;
            _latency = ms;
          });
        });
        setState(() {
          _capturing = true;
          _error = null;
        });
      }
    } catch (e) {
      setState(() => _error = '$e');
    }
  }

  Future<void> _stop() async {
    await _audio.stop();
    setState(() => _playing = false);
  }

  @override
  void dispose() {
    _levelTimer?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final ids = _selected.toList();
    final ready = ids.length >= 2;

    return Scaffold(
      appBar: AppBar(
        title: const Text('Çift Ses'),
        actions: [
          IconButton(
            tooltip: 'Tema',
            onPressed: () => showThemeSheet(context, widget.settings),
            icon: const Icon(Icons.palette_outlined),
          ),
          if (AudioService.supported)
            IconButton(
              tooltip: 'Cihazları yenile',
              onPressed: _refresh,
              icon: const Icon(Icons.refresh),
            ),
        ],
      ),
      body: !AudioService.supported
          ? const Center(
              child: Padding(
                padding: EdgeInsets.all(24),
                child: Text(
                  'Masaüstü sürümü henüz hazır değil.\nŞimdilik sadece Android çalışıyor.',
                  textAlign: TextAlign.center,
                ),
              ),
            )
          : ListView(
              padding: const EdgeInsets.all(16),
              children: [
                const Text(
                  '1. Önce iki kulaklığı/hoparlörü telefona bağla.\n'
                  '2. Aşağıdan iki çıkış seç.\n'
                  '3. Test sesi ya da kendi müzik dosyanı çal.',
                ),
                const SizedBox(height: 16),
                if (_devices.isEmpty)
                  const Text("Hiç ses çıkışı bulunamadı. Yenile'ye bas."),
                ..._devices.map(
                  (d) => CheckboxListTile(
                    value: _selected.contains(d.id),
                    title: Text(d.name),
                    subtitle: Text(d.type),
                    onChanged: (v) => setState(() {
                      if (v == true) {
                        _selected.add(d.id);
                      } else {
                        _selected.remove(d.id);
                      }
                    }),
                  ),
                ),
                const SizedBox(height: 8),
                if (!ready)
                  const Text(
                    'Test sesi ve müzik için en az 2 çıkış seçmelisin.',
                    style: TextStyle(color: Colors.orange),
                  ),
                const SizedBox(height: 8),
                Card(
                  child: Padding(
                    padding: const EdgeInsets.all(12),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        const Text(
                          'Arka plan modu',
                          style: TextStyle(fontWeight: FontWeight.bold),
                        ),
                        const SizedBox(height: 4),
                        const Text(
                          "Telefonda başka bir uygulamada (YouTube, Spotify...) çalan sesi "
                          "yakalayıp seçtiğin çıkışlara verir. Uygulamayı kapatsan da "
                          "bildirimle arka planda çalışır.\n\n"
                          "İpucu: Telefonun zaten kullandığı kulaklığı seçme, onda ses "
                          "iki kez çalar. Sadece ikinci kulaklığı seç.",
                        ),
                        const SizedBox(height: 8),
                        FilledButton.icon(
                          onPressed: _capturing || ids.isNotEmpty
                              ? () => _toggleCapture(ids)
                              : null,
                          icon: Icon(_capturing ? Icons.stop : Icons.headphones),
                          label: Text(_capturing
                              ? 'Arka plan modunu durdur'
                              : 'Telefonun sesini yakala ve ver'),
                        ),
                        if (_capturing) ...[
                          const SizedBox(height: 8),
                          LinearProgressIndicator(
                            value: (_level * 8).clamp(0.0, 1.0),
                          ),
                          const SizedBox(height: 4),
                          Text(_level > 0.001
                              ? 'Ses yakalanıyor'
                              : 'Ses gelmiyor. Bir şey çalmıyor olabilir, durdurup tekrar başlatmayı dene. O uygulama sesini yakalatmıyor da olabilir.'),
                          if (_latency >= 0)
                            Text('Ek gecikme: $_latency ms'),
                        ],
                      ],
                    ),
                  ),
                ),
                const SizedBox(height: 8),
                FilledButton.icon(
                  onPressed:
                      ready ? () => _run(() => _audio.playTone(ids)) : null,
                  icon: const Icon(Icons.volume_up),
                  label: const Text('Test sesi çal'),
                ),
                const SizedBox(height: 8),
                OutlinedButton.icon(
                  onPressed: _pickFile,
                  icon: const Icon(Icons.audio_file),
                  label: Text(_filePath == null
                      ? 'Müzik dosyası seç'
                      : _filePath!.split('/').last),
                ),
                const SizedBox(height: 8),
                FilledButton.icon(
                  onPressed: ready && _filePath != null
                      ? () => _run(() => _audio.playFile(_filePath!, ids))
                      : null,
                  icon: const Icon(Icons.play_arrow),
                  label: const Text('Müziği ikisinden birden çal'),
                ),
                const SizedBox(height: 8),
                if (_playing)
                  FilledButton.tonalIcon(
                    onPressed: _stop,
                    icon: const Icon(Icons.stop),
                    label: const Text('Durdur'),
                  ),
                if (_error != null) ...[
                  const SizedBox(height: 16),
                  Text(
                    'Hata: $_error',
                    style: TextStyle(color: Theme.of(context).colorScheme.error),
                  ),
                ],
              ],
            ),
    );
  }
}
