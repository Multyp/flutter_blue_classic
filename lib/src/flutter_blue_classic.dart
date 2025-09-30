import 'flutter_blue_classic_platform_interface.dart';
import 'model/bluetooth_connection.dart';
import 'model/bluetooth_device.dart';

class FlutterBlueClassic {
  final _instance = FlutterBlueClassicPlatform.instance;

  /// Indicates whether your app is using the fine location feature.
  ///
  /// Note that you have to either define the ACCESS_FINE_LOCATION permission and set this [_usesFineLocation] to true or the
  /// usesPermissionFlags="neverForLocation" on the relevant &lt;uses-permission&gt; manifest tag and set this to false
  final bool usesFineLocation;

  FlutterBlueClassic({this.usesFineLocation = false});

  /// Checks whether the device supports Bluetooth
  Future<bool> get isSupported => _instance.isSupported();

  /// Checks whether Bluetooth is enabled on the device
  Future<bool> get isEnabled => _instance.isEnabled();

  /// Returns the current adapter state
  Future<BluetoothAdapterState> get adapterStateNow =>
      _instance.adapterStateNow();

  /// Returns an event stream for all adapter state changes
  Stream<BluetoothAdapterState> get adapterState => _instance.adapterState();

  /// Returns the list of bonded devices.
  Future<List<BluetoothDevice>?> get bondedDevices => _instance.bondedDevices();

  /// This will attempt to start scanning for Bluetooth devices.
  void startScan() => _instance.startScan(usesFineLocation);

  /// This will attempt to stop scanning for Bluetooth devices.
  void stopScan() => _instance.stopScan();

  /// Returns an event stream about whether the device is currently scanning for Bluetooth devices
  Stream<bool> get isScanning => _instance.isScanning();

  /// Checks whether the device is currently scanning for bluetooth devices
  Future<bool> get isScanningNow => _instance.isScanningNow();

  /// Returns an event stream for every bluetooth device found during scan
  Stream<BluetoothDevice> get scanResults => _instance.scanResults();

  /// Requests to turns the bluetooth adapter on.
  void turnOn() => _instance.turnOn();

  /// Tries to create a bond to the device with the given address.
  ///
  /// Returns whether the bond was successfully created.
  Future<bool> bondDevice(String address) => _instance.bondDevice(address);

  /// Gets available UUIDs from a bonded Bluetooth device.
  ///
  /// Returns a list of maps containing UUID information including the UUID string and service name.
  /// Each map contains:
  /// - 'uuid': The UUID string
  /// - 'name': Human-readable service name
  Future<List<Map<String, dynamic>>> getDeviceUuids(String address) =>
      _instance.getDeviceUuids(address);

  /// Performs SDP (Service Discovery Protocol) lookup on a Bluetooth device.
  ///
  /// Returns a list of maps containing service information including UUID, channel, and service name.
  /// Each map contains:
  /// - 'uuid': The UUID string
  /// - 'channel': The RFCOMM channel number (-1 if not determinable)
  /// - 'name': Human-readable service name
  ///
  /// Note: Channel numbers may be -1 if not determinable through the Android API.
  /// This is a limitation of the Android Bluetooth API which doesn't provide direct access to SDP records.
  Future<List<Map<String, dynamic>>> performSdpLookup(String address) =>
      _instance.performSdpLookup(address);

  /// Tries to create a connection to the device with the given address.
  ///
  /// You can optionally specify a UUID for the service to connect to. If not provided,
  /// the well-known SPP UUID will be used.
  Future<BluetoothConnection?> connect(String address, {String? uuid}) =>
      _instance.connect(address, uuid: uuid);

  /// Tries to create a connection to a specific RFCOMM channel on the device.
  ///
  /// This method allows you to connect directly to a specific RFCOMM channel (1-30)
  /// without going through UUID-based service discovery. This is useful when you know
  /// the exact channel number from previous SDP lookups or device documentation.
  ///
  /// [address] - The MAC address of the Bluetooth device
  /// [channel] - The RFCOMM channel number (1-30) to connect to
  Future<BluetoothConnection?> connectToChannel(String address, int channel) =>
      _instance.connectToChannel(address, channel);
}

/// State of the Bluetooth adapter
enum BluetoothAdapterState { unknown, turningOn, on, turningOff, off }

/// Bonding state on a device
enum BluetoothBondState { none, bonding, bonded }
