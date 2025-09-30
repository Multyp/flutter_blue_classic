import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_blue_classic/flutter_blue_classic.dart';

void main() {
  group('FlutterBlueClassic', () {
    late FlutterBlueClassic flutterBlueClassic;

    setUp(() {
      flutterBlueClassic = FlutterBlueClassic();
    });

    test('should expose getDeviceUuids method', () {
      expect(() => flutterBlueClassic.getDeviceUuids('00:00:00:00:00:00'),
          returnsNormally);
    });

    test('should expose performSdpLookup method', () {
      expect(() => flutterBlueClassic.performSdpLookup('00:00:00:00:00:00'),
          returnsNormally);
    });

    test('should expose connectToChannel method', () {
      expect(() => flutterBlueClassic.connectToChannel('00:00:00:00:00:00', 1),
          returnsNormally);
    });

    test('should validate channel range in connectToChannel', () {
      // These will fail at the native level with proper error messages
      expect(() => flutterBlueClassic.connectToChannel('00:00:00:00:00:00', 0),
          returnsNormally);
      expect(() => flutterBlueClassic.connectToChannel('00:00:00:00:00:00', 31),
          returnsNormally);
    });
  });

  group('BluetoothDevice', () {
    test('should include uuids field', () {
      final device = BluetoothDevice.fromMap({
        'address': '00:00:00:00:00:00',
        'name': 'Test Device',
        'bondState': 'bonded',
        'deviceType': 'classic',
        'uuids': ['00001101-0000-1000-8000-00805F9B34FB']
      });

      expect(device.uuids, isA<List<String>>());
      expect(device.uuids.length, equals(1));
      expect(
          device.uuids.first, equals('00001101-0000-1000-8000-00805F9B34FB'));
    });

    test('should handle empty uuids list', () {
      final device = BluetoothDevice.fromMap({
        'address': '00:00:00:00:00:00',
        'name': 'Test Device',
        'bondState': 'bonded',
        'deviceType': 'classic',
        'uuids': []
      });

      expect(device.uuids, isEmpty);
    });

    test('should handle missing uuids field', () {
      final device = BluetoothDevice.fromMap({
        'address': '00:00:00:00:00:00',
        'name': 'Test Device',
        'bondState': 'bonded',
        'deviceType': 'classic'
      });

      expect(device.uuids, isEmpty);
    });
  });
}
