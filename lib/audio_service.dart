import 'dart:io';

import 'package:flutter/services.dart';

class OutputDevice {
  final int id;
  final String name;
  final String type;
  const OutputDevice(this.id, this.name, this.type);

  String get label => '$name ($type)';
}

/// Android'de yerel (Kotlin) koda köprü. Masaüstü henüz desteklenmiyor.
class AudioService {
  static const _channel = MethodChannel('cift_ses/audio');

  static bool get supported => Platform.isAndroid;

  Future<List<OutputDevice>> listOutputs() async {
    final raw = await _channel.invokeListMethod<Map>('listOutputs') ?? [];
    return raw
        .map((m) => OutputDevice(
              m['id'] as int,
              m['name'] as String,
              m['type'] as String,
            ))
        .toList();
  }

  Future<void> playTone(List<int> deviceIds) =>
      _channel.invokeMethod('playTone', {'deviceIds': deviceIds});

  Future<void> playFile(String path, List<int> deviceIds) =>
      _channel.invokeMethod('playFile', {'path': path, 'deviceIds': deviceIds});

  Future<void> stop() => _channel.invokeMethod('stop');

  /// Telefondaki diğer uygulamaların sesini yakalayıp seçili çıkışlara verir.
  /// Arka planda (bildirimli bir servisle) çalışmaya devam eder.
  Future<void> startCapture(List<int> deviceIds) =>
      _channel.invokeMethod('startCapture', {'deviceIds': deviceIds});

  Future<void> stopCapture() => _channel.invokeMethod('stopCapture');

  /// Yakalanan sesin anlık seviyesi (0.0 - 1.0). 0 ise ses gelmiyor demektir.
  Future<double> captureLevel() async =>
      await _channel.invokeMethod<double>('captureLevel') ?? 0.0;

  /// Yakalama durumu: çalışıyor mu, son hata ne.
  Future<({bool active, String? error})> captureStatus() async {
    final m = await _channel.invokeMapMethod<String, dynamic>('captureStatus') ?? {};
    return (active: m['active'] == true, error: m['error'] as String?);
  }

  /// Ölçülen gerçek ek gecikme (ms). -1 ise henüz ölçülemedi.
  Future<int> captureLatency() async =>
      await _channel.invokeMethod<int>('captureLatency') ?? -1;
}
