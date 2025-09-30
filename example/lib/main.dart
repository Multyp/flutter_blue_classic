import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter_blue_classic/flutter_blue_classic.dart';
import 'device_screen.dart';

void main() {
  runApp(const MyApp());
}

class MyApp extends StatelessWidget {
  const MyApp({super.key});

  @override
  Widget build(BuildContext context) {
    return const MaterialApp(home: MainScreen());
  }
}

class MainScreen extends StatefulWidget {
  const MainScreen({super.key});

  @override
  State<MainScreen> createState() => _MainScreenState();
}

class _MainScreenState extends State<MainScreen> {
  final _flutterBlueClassicPlugin = FlutterBlueClassic();

  BluetoothAdapterState _adapterState = BluetoothAdapterState.unknown;
  StreamSubscription? _adapterStateSubscription;

  final Set<BluetoothDevice> _scanResults = {};
  StreamSubscription? _scanSubscription;

  bool _isScanning = false;
  int? _connectingToIndex;
  StreamSubscription? _scanningStateSubscription;

  @override
  void initState() {
    super.initState();
    initPlatformState();
  }

  Future<void> initPlatformState() async {
    BluetoothAdapterState adapterState = _adapterState;

    try {
      adapterState = await _flutterBlueClassicPlugin.adapterStateNow;
      _adapterStateSubscription =
          _flutterBlueClassicPlugin.adapterState.listen((current) {
        if (mounted) setState(() => _adapterState = current);
      });
      _scanSubscription =
          _flutterBlueClassicPlugin.scanResults.listen((device) {
        if (mounted) setState(() => _scanResults.add(device));
      });
      _scanningStateSubscription =
          _flutterBlueClassicPlugin.isScanning.listen((isScanning) {
        if (mounted) setState(() => _isScanning = isScanning);
      });
    } catch (e) {
      if (kDebugMode) print(e);
    }

    if (!mounted) return;

    setState(() {
      _adapterState = adapterState;
    });
  }

  @override
  void dispose() {
    _adapterStateSubscription?.cancel();
    _scanSubscription?.cancel();
    _scanningStateSubscription?.cancel();
    super.dispose();
  }

  Future<void> _connectToDevice(String address, int index, [String? uuid]) async {
    BluetoothConnection? connection;
    setState(() => _connectingToIndex = index);
    try {
      connection = await _flutterBlueClassicPlugin.connect(address, uuid: uuid);
      if (!mounted) return;
      if (connection != null && connection.isConnected) {
        if (mounted) setState(() => _connectingToIndex = null);
        Navigator.push(
            context,
            MaterialPageRoute(
                builder: (context) => DeviceScreen(connection: connection!)));
      }
    } catch (e) {
      if (mounted) setState(() => _connectingToIndex = null);
      if (kDebugMode) print(e);
      connection?.dispose();
      ScaffoldMessenger.maybeOf(context)?.showSnackBar(
          const SnackBar(content: Text("Error connecting to device")));
    }
  }

  Future<void> _connectToChannel(String address, int channel) async {
    BluetoothConnection? connection;
    try {
      connection =
          await _flutterBlueClassicPlugin.connectToChannel(address, channel);
      if (!mounted) return;
      if (connection != null && connection.isConnected) {
        Navigator.push(
            context,
            MaterialPageRoute(
                builder: (context) => DeviceScreen(connection: connection!)));
      }
    } catch (e) {
      if (kDebugMode) print("Error connecting to channel $channel: $e");
      connection?.dispose();
      ScaffoldMessenger.maybeOf(context)?.showSnackBar(
          SnackBar(content: Text("Error connecting to channel $channel")));
    }
  }

  @override
  Widget build(BuildContext context) {
    List<BluetoothDevice> scanResults = _scanResults.toList();

    return Scaffold(
      appBar: AppBar(
        title: const Text('FlutterBlueClassic example app'),
      ),
      body: ListView(
        children: [
          ListTile(
            title: const Text("Bluetooth Adapter state"),
            subtitle: const Text("Tap to enable"),
            trailing: Text(_adapterState.name),
            leading: const Icon(Icons.settings_bluetooth),
            onTap: () => _flutterBlueClassicPlugin.turnOn(),
          ),
          const Divider(),
          if (scanResults.isEmpty)
            const Center(child: Text("No devices found yet"))
          else
            for (var (index, result) in scanResults.indexed)
              Card(
                child: ExpansionTile(
                  title: Text("${result.name ?? "???"} (${result.address})"),
                  subtitle: Text(
                      "Bondstate: ${result.bondState.name}, Device type: ${result.type.name}, UUIDs: ${result.uuids.length}"),
                  trailing: index == _connectingToIndex
                      ? const CircularProgressIndicator()
                      : Text("${result.rssi} dBm"),
                  children: [
                    if (result.uuids.isNotEmpty)
                      Padding(
                        padding: const EdgeInsets.all(8.0),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            const Text("Available UUIDs:",
                                style: TextStyle(fontWeight: FontWeight.bold)),
                            for (final uuid in result.uuids)
                              Padding(
                                padding:
                                    const EdgeInsets.symmetric(vertical: 2.0),
                                child: Text("• $uuid",
                                    style: const TextStyle(fontSize: 12)),
                              ),
                          ],
                        ),
                      ),
                    ButtonBar(
                      children: [
                        TextButton(
                          onPressed: () async {
                            try {
                              final uuids = await _flutterBlueClassicPlugin
                                  .getDeviceUuids(result.address);
                              if (!mounted) return;
                              showDialog(
                                context: context,
                                builder: (context) => AlertDialog(
                                  title: const Text("Device UUIDs"),
                                  content: SizedBox(
                                    width: double.maxFinite,
                                    child: ListView.builder(
                                      shrinkWrap: true,
                                      itemCount: uuids.length,
                                      itemBuilder: (context, index) {
                                        final uuidInfo = uuids[index];
                                        return ListTile(
                                          title: Text(
                                              uuidInfo['name'] ?? 'Unknown'),
                                          subtitle:
                                              Text(uuidInfo['uuid'] ?? ''),
                                        );
                                      },
                                    ),
                                  ),
                                  actions: [
                                    TextButton(
                                      onPressed: () =>
                                          Navigator.of(context).pop(),
                                      child: const Text("OK"),
                                    ),
                                  ],
                                ),
                              );
                            } catch (e) {
                              if (kDebugMode) print("Error getting UUIDs: $e");
                            }
                          },
                          child: const Text("Get UUIDs"),
                        ),
                        TextButton(
                          onPressed: () async {
                            try {
                              final services = await _flutterBlueClassicPlugin
                                  .performSdpLookup(result.address);
                              if (!mounted) return;
                              showDialog(
                                context: context,
                                builder: (context) => AlertDialog(
                                  title: const Text("SDP Services"),
                                  content: SizedBox(
                                    width: double.maxFinite,
                                    child: ListView.builder(
                                      shrinkWrap: true,
                                      itemCount: services.length,
                                      itemBuilder: (context, index) {
                                        final service = services[index];
                                        final channels = service['channels'] as List<dynamic>? ?? [];
                                        return ExpansionTile(
                                          title: Text(
                                              service['name'] ?? 'Unknown'),
                                          subtitle: Column(
                                            crossAxisAlignment:
                                                CrossAxisAlignment.start,
                                            children: [
                                              Text(
                                                  "UUID: ${service['uuid'] ?? ''}"),
                                              Text(
                                                  "Suggested channels: ${channels.isEmpty ? 'None' : channels.length.toString()}"),
                                            ],
                                          ),
                                          children: [
                                            // Always provide option to connect via UUID first
                                            ListTile(
                                              leading: const Icon(Icons.bluetooth_connected, color: Colors.blue),
                                              title: const Text("Connect via UUID (Recommended)"),
                                              subtitle: const Text("Let Android find the correct channel"),
                                              trailing: IconButton(
                                                icon: const Icon(Icons.link),
                                                onPressed: () async {
                                                  Navigator.of(context).pop();
                                                  await _connectToDevice(result.address, -1, service['uuid']);
                                                },
                                                tooltip: "Connect using UUID",
                                              ),
                                            ),
                                            const Divider(),
                                            if (channels.isNotEmpty) ...[
                                              const Padding(
                                                padding: EdgeInsets.all(8.0),
                                                child: Text(
                                                  "Or try specific channels:",
                                                  style: TextStyle(fontWeight: FontWeight.bold, fontSize: 12),
                                                ),
                                              ),
                                              for (final channel in channels)
                                                ListTile(
                                                  leading: Icon(Icons.radio_button_checked, 
                                                      color: Colors.orange[700], size: 16),
                                                  title: Text("Channel $channel"),
                                                  subtitle: Text("Direct connection to RFCOMM channel"),
                                                  trailing: IconButton(
                                                    icon: const Icon(Icons.settings_ethernet),
                                                    onPressed: () async {
                                                      Navigator.of(context).pop();
                                                      await _connectToChannel(
                                                          result.address, channel);
                                                    },
                                                    tooltip: "Connect to channel $channel",
                                                  ),
                                                ),
                                            ] else
                                              const Padding(
                                                padding: EdgeInsets.all(16.0),
                                                child: Text(
                                                    "No suggested channels for this service type.",
                                                    style: TextStyle(fontStyle: FontStyle.italic)),
                                              ),
                                          ],
                                        );
                                      },
                                    ),
                                  ),
                                  actions: [
                                    TextButton(
                                      onPressed: () =>
                                          Navigator.of(context).pop(),
                                      child: const Text("OK"),
                                    ),
                                  ],
                                ),
                              );
                            } catch (e) {
                              if (kDebugMode)
                                print("Error performing SDP lookup: $e");
                            }
                          },
                          child: const Text("SDP Lookup"),
                        ),
                        TextButton(
                          onPressed: () =>
                              _connectToDevice(result.address, index),
                          child: const Text("Connect"),
                        ),
                      ],
                    ),
                  ],
                ),
              )
        ],
      ),
      floatingActionButton: FloatingActionButton.extended(
        onPressed: () {
          if (_isScanning) {
            _flutterBlueClassicPlugin.stopScan();
          } else {
            _scanResults.clear();
            _flutterBlueClassicPlugin.startScan();
          }
        },
        label: Text(_isScanning ? "Scanning..." : "Start device scan"),
        icon: Icon(_isScanning ? Icons.bluetooth_searching : Icons.bluetooth),
      ),
    );
  }
}
