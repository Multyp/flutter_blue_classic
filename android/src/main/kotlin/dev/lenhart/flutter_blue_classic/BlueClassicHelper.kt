package dev.lenhart.flutter_blue_classic

import android.Manifest
import android.annotation.TargetApi
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.os.ParcelUuid
import androidx.annotation.RequiresPermission
import java.util.UUID

class BlueClassicHelper {
    companion object {
        const val NAMESPACE: String = "blue_classic"
        const val METHOD_CHANNEL_NAME: String = "$NAMESPACE/methods"
        const val ERROR_ADDRESS_INVALID: String = "addressInvalid"
        const val ERROR_UUID_INVALID: String = "uuidInvalid"
        const val ERROR_CONNECTION_INVALID: String = "connectionInvalid"
        const val ERROR_COULD_NOT_CONNECT: String = "couldNotConnect"
        const val ERROR_WRITE_FAILED: String = "writeFailed"
        const val ERROR_ARGUMENT_MISSING: String = "argumentMissing"
        const val ERROR_PERMISSION_DENIED = "permissionDenied"
        const val ERROR_SDP_FAILED: String = "sdpFailed"
        const val ERROR_CHANNEL_NOT_FOUND: String = "channelNotFound"

        fun adapterStateString(state: Int): String {
            return when (state) {
                BluetoothAdapter.STATE_OFF -> "off"
                BluetoothAdapter.STATE_ON -> "on"
                BluetoothAdapter.STATE_TURNING_OFF -> "turningOff"
                BluetoothAdapter.STATE_TURNING_ON -> "turningOn"
                else -> "unknown"
            }
        }


        fun bondStateString(state: Int): String {
            return when (state) {
                BluetoothDevice.BOND_BONDING -> "bonding"
                BluetoothDevice.BOND_BONDED -> "bonded"
                BluetoothDevice.BOND_NONE -> "none"
                else -> "unknown"
            }
        }

        fun deviceTypeString(type: Int): String {
            return when (type) {
                BluetoothDevice.DEVICE_TYPE_LE -> "le"
                BluetoothDevice.DEVICE_TYPE_CLASSIC -> "classic"
                BluetoothDevice.DEVICE_TYPE_DUAL -> "dual"
                else -> "unknown"
            }
        }

        @RequiresPermission(value = Manifest.permission.BLUETOOTH_CONNECT)
        fun bluetoothDeviceToMap(
            device: BluetoothDevice,
            rssi: Short? = null
        ): MutableMap<String, Any?> {
            val entry: MutableMap<String, Any?> = HashMap()
            entry["address"] = device.address
            entry["name"] = device.name
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                entry["alias"] = device.alias
            }
            entry["bondState"] = bondStateString(device.bondState)
            entry["deviceType"] = deviceTypeString(device.type)
            entry["rssi"] = rssi
            entry["uuids"] = device.uuids?.map { it.uuid.toString() } ?: emptyList<String>()
            return entry
        }

        /**
         * Converts a ParcelUuid array to a list of UUID strings
         */
        fun parcelUuidsToStringList(uuids: Array<ParcelUuid>?): List<String> {
            return uuids?.map { it.uuid.toString() } ?: emptyList()
        }

        /**
         * Converts a list of UUID objects to a list of maps containing UUID info
         */
        fun uuidsToMapList(uuids: Array<ParcelUuid>?): List<Map<String, Any?>> {
            return uuids?.map { parcelUuid ->
                mapOf(
                    "uuid" to parcelUuid.uuid.toString(),
                    "name" to getServiceName(parcelUuid.uuid)
                )
            } ?: emptyList()
        }

        /**
         * Returns a human-readable name for common Bluetooth service UUIDs
         */
        fun getServiceName(uuid: UUID): String {
            return when (uuid.toString().uppercase()) {
                "00001101-0000-1000-8000-00805F9B34FB" -> "Serial Port Profile (SPP)"
                "0000110A-0000-1000-8000-00805F9B34FB" -> "Audio Source"
                "0000110B-0000-1000-8000-00805F9B34FB" -> "Audio Sink"
                "0000110C-0000-1000-8000-00805F9B34FB" -> "A/V Remote Control Target"
                "0000110E-0000-1000-8000-00805F9B34FB" -> "A/V Remote Control"
                "0000111E-0000-1000-8000-00805F9B34FB" -> "Handsfree"
                "0000111F-0000-1000-8000-00805F9B34FB" -> "Handsfree Audio Gateway"
                "00001108-0000-1000-8000-00805F9B34FB" -> "Headset"
                "00001112-0000-1000-8000-00805F9B34FB" -> "Headset Audio Gateway"
                "00001124-0000-1000-8000-00805F9B34FB" -> "Human Interface Device"
                "00001106-0000-1000-8000-00805F9B34FB" -> "OBEX Object Push"
                "00001105-0000-1000-8000-00805F9B34FB" -> "OBEX File Transfer"
                else -> "Unknown Service"
            }
        }
    }
}
