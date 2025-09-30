package dev.lenhart.flutter_blue_classic

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.util.Log
import androidx.annotation.RequiresPermission
import dev.lenhart.flutter_blue_classic.FlutterBlueClassicPlugin.Companion.TAG
import java.io.IOException
import java.lang.reflect.Method
import java.util.UUID
import java.util.concurrent.*
import kotlinx.coroutines.*


abstract class BluetoothConnection(
    private val bluetoothAdapter: BluetoothAdapter
) {

    companion object {
        private val DEFAULT_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val SDP_TIMEOUT_MS = 500L
        private const val PROBE_TIMEOUT_MS = 300L
        private const val MAX_PARALLEL_PROBES = 3
    }

    private var connectionThread: ConnectionThread? = null

    /**
     * Data class to hold detailed information about a discovered RFCOMM channel.
     */
    data class ChannelInfo(
        val channel: Int,
        val serviceName: String,
        val channelName: String? = null,  // Actual name from SDP record
        val discoveryMethod: DiscoveryMethod,
        val verified: Boolean = false,
        val protocolDescriptor: String? = null
    )

    enum class DiscoveryMethod {
        SDP_REFLECTION,    // Found via SDP reflection
        PROBE_VERIFIED,    // Verified by successful connection probe
        PROBE_SOCKET,      // Socket created but not connection-verified
        SUGGESTED          // Educated guess based on UUID
    }

    /**
     * Checks if a Bluetooth connection is currently active.
     *
     * @return `true` if a connection is active and not in the process of closing, `false` otherwise.
     */
    private fun isConnected(): Boolean {
        val thread = connectionThread
        return thread != null && !thread.requestedClosing && thread.isAlive && !thread.isInterrupted
    }

    /**
     * Connects to a given bluetooth address.
     *
     * @param address The bluetooth address to connect to.
     * @param uuid The UUID of the service to connect to. If null, the default UUID will be used.
     * @throws IOException if the connection fails, or if the device is already connected.
     * @throws SecurityException if the required bluetooth permissions are not granted.
     */
    @Throws(IOException::class)
    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN])
    fun connect(address: String?, uuid: UUID?) {
        if (isConnected()) {
            throw IOException("already connected")
        }
        val device = bluetoothAdapter.getRemoteDevice(address)
            ?: throw IOException("device not found")
        val socket = device.createRfcommSocketToServiceRecord(uuid ?: DEFAULT_UUID)
            ?: throw IOException("socket connection not established")

        // Cancel discovery just to be sure
        bluetoothAdapter.cancelDiscovery()
        socket.connect()
        connectionThread = ConnectionThread(socket).also { it.start() }
    }

    /**
     * Connects to a specific RFCOMM channel on a given bluetooth address.
     *
     * @param address The bluetooth address to connect to.
     * @param channel The RFCOMM channel number (1-30) to connect to.
     * @throws IOException if the connection fails, or if the device is already connected.
     * @throws SecurityException if the required bluetooth permissions are not granted.
     */
    @Throws(IOException::class)
    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN])
    fun connectToChannel(address: String?, channel: Int) {
        if (isConnected()) {
            throw IOException("already connected")
        }
        if (channel < 1 || channel > 30) {
            throw IOException("invalid channel number: $channel (must be 1-30)")
        }
        val device = bluetoothAdapter.getRemoteDevice(address)
            ?: throw IOException("device not found")

        val socket = createRfcommSocketToChannel(device, channel)
            ?: throw IOException("socket connection not established for channel $channel")

        // Cancel discovery just to be sure
        bluetoothAdapter.cancelDiscovery()
        socket.connect()
        connectionThread = ConnectionThread(socket).also { it.start() }
    }

    /**
     * Creates an RFCOMM socket to a specific channel using reflection.
     * This is necessary because Android doesn't provide a direct API for channel-specific connections.
     *
     * @param device The Bluetooth device to connect to.
     * @param channel The RFCOMM channel number.
     * @return BluetoothSocket or null if creation fails.
     */
    private fun createRfcommSocketToChannel(device: BluetoothDevice, channel: Int): BluetoothSocket? {
        return try {
            // Use reflection to access the hidden createRfcommSocket method
            val method: Method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
            method.invoke(device, channel) as BluetoothSocket
        } catch (e: Exception) {
            Log.e(TAG, "Could not create RFCOMM socket for channel $channel", e)
            null
        }
    }

    /**
     * Gets available UUIDs from a bonded device.
     *
     * @param device The Bluetooth device to get UUIDs from.
     * @return List of UUID strings, or empty list if none found.
     */
    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_CONNECT])
    fun getDeviceUuids(device: BluetoothDevice): List<String> {
        return try {
            device.uuids?.map { it.uuid.toString() } ?: emptyList()
        } catch (e: SecurityException) {
            Log.e(TAG, "Permission denied when getting device UUIDs", e)
            emptyList()
        } catch (e: Exception) {
            Log.e(TAG, "Error getting device UUIDs", e)
            emptyList()
        }
    }

    /**
     * Enhanced SDP lookup that returns detailed channel information.
     * Optimized with parallel probing and shorter timeouts.
     *
     * @param device The Bluetooth device to perform SDP on.
     * @return Map of UUID strings to list of Maps containing channel details (Flutter-compatible).
     */
    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_CONNECT])
    fun performSdpLookup(device: BluetoothDevice): Map<String, List<Map<String, Any>>> {
        val services = mutableMapOf<String, List<Map<String, Any>>>()
        val startTime = System.currentTimeMillis()
        
        // Try SDP refresh with timeout
        try {
            val sdpClass = Class.forName("android.bluetooth.BluetoothDevice")
            val method = sdpClass.getMethod("fetchUuidsWithSdp")
            val result = method.invoke(device) as Boolean
            
            if (result) {
                // Wait briefly for SDP to complete
                Thread.sleep(SDP_TIMEOUT_MS)
            }
        } catch (e: Exception) {
            Log.w(TAG, "SDP refresh failed, using cached UUIDs", e)
        }
        
        // Get UUIDs and discover channels
        val uuidList = device.uuids?.toList() ?: emptyList()
        Log.d(TAG, "Starting channel discovery for ${uuidList.size} UUIDs")
        
        for (parcelUuid in uuidList) {
            val uuid = parcelUuid.uuid.toString()
            val serviceName = getServiceNameForUuid(uuid)
            Log.d(TAG, "Discovering channels for $serviceName ($uuid)")
            
            val discoveredChannels = mutableListOf<ChannelInfo>()
            
            // Approach 1: Try SDP reflection
            val sdpChannels = getSdpChannelsViaReflection(device, parcelUuid.uuid)
            sdpChannels.forEach { (channel, channelName) ->
                discoveredChannels.add(
                    ChannelInfo(
                        channel = channel,
                        serviceName = serviceName,
                        channelName = channelName,
                        discoveryMethod = DiscoveryMethod.SDP_REFLECTION,
                        verified = false,
                        protocolDescriptor = "RFCOMM Channel $channel (via SDP)${if (channelName != null) " - $channelName" else ""}"
                    )
                )
            }
            
            // Approach 2: Parallel probing if no SDP results
            if (discoveredChannels.isEmpty()) {
                val probedChannels = probeChannelsParallel(device, parcelUuid.uuid, serviceName)
                discoveredChannels.addAll(probedChannels)
            }
            
            // Approach 3: Add suggested channels as fallback
            if (discoveredChannels.isEmpty()) {
                val suggestedChannels = getSuggestedChannelsForUuid(uuid.uppercase())
                suggestedChannels.forEach { channel ->
                    discoveredChannels.add(
                        ChannelInfo(
                            channel = channel,
                            serviceName = serviceName,
                            discoveryMethod = DiscoveryMethod.SUGGESTED,
                            verified = false,
                            protocolDescriptor = "RFCOMM Channel $channel (suggested)"
                        )
                    )
                }
            }
            
            // Convert ChannelInfo objects to Maps for Flutter compatibility
            val channelMaps = discoveredChannels.distinctBy { it.channel }.sortedBy { it.channel }.map { info ->
                mapOf(
                    "channel" to info.channel,
                    "serviceName" to info.serviceName,
                    "channelName" to (info.channelName ?: ""),
                    "discoveryMethod" to info.discoveryMethod.name,
                    "verified" to info.verified,
                    "protocolDescriptor" to (info.protocolDescriptor ?: "")
                )
            }
            
            services[uuid] = channelMaps
            
            val verifiedCount = discoveredChannels.count { it.verified }
            Log.d(TAG, "$serviceName: Found ${discoveredChannels.size} channels " +
                    "($verifiedCount verified) - ${discoveredChannels.map { it.channel }}")
        }
        
        val totalTime = System.currentTimeMillis() - startTime
        Log.d(TAG, "SDP lookup completed in ${totalTime}ms")
        
        return services
    }

    /**
     * Gets a human-readable service name for a given UUID.
     */
    private fun getServiceNameForUuid(uuid: String): String {
        return when (uuid.uppercase()) {
            "00001101-0000-1000-8000-00805F9B34FB" -> "Serial Port (SPP)"
            "0000111E-0000-1000-8000-00805F9B34FB" -> "Handsfree"
            "00001108-0000-1000-8000-00805F9B34FB" -> "Headset"
            "00001124-0000-1000-8000-00805F9B34FB" -> "Human Interface Device (HID)"
            "00001106-0000-1000-8000-00805F9B34FB" -> "OBEX Object Push"
            "00001105-0000-1000-8000-00805F9B34FB" -> "OBEX File Transfer"
            "0000110A-0000-1000-8000-00805F9B34FB" -> "Audio Source"
            "0000110B-0000-1000-8000-00805F9B34FB" -> "Audio Sink"
            "0000110C-0000-1000-8000-00805F9B34FB" -> "A/V Remote Control Target"
            "0000110E-0000-1000-8000-00805F9B34FB" -> "A/V Remote Control"
            "00001112-0000-1000-8000-00805F9B34FB" -> "Headset Audio Gateway"
            "0000111F-0000-1000-8000-00805F9B34FB" -> "Handsfree Audio Gateway"
            "00001132-0000-1000-8000-00805F9B34FB" -> "Message Access Server"
            "00001116-0000-1000-8000-00805F9B34FB" -> "NAP (Network Access Point)"
            "00001117-0000-1000-8000-00805F9B34FB" -> "PANU (Personal Area Network User)"
            else -> "Unknown Service"
        }
    }

    /**
     * Attempts to get SDP channel information via reflection (optimized).
     * Extracts both channel number and service name from SDP records.
     */
    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_CONNECT])
    private fun getSdpChannelsViaReflection(device: BluetoothDevice, uuid: UUID): List<Pair<Int, String?>> {
        val channels = mutableListOf<Pair<Int, String?>>()
        
        // Try multiple approaches to get SDP information
        
        // Approach 1: Try getUuids() which may have cached SDP info
        try {
            val parcelUuids = device.uuids
            parcelUuids?.forEach { parcelUuid ->
                if (parcelUuid.uuid == uuid) {
                    // Try to extract service name via reflection
                    try {
                        val parcelUuidClass = parcelUuid.javaClass
                        val getServiceName = parcelUuidClass.getDeclaredMethod("getServiceName")
                        getServiceName.isAccessible = true
                        val serviceName = getServiceName.invoke(parcelUuid) as? String
                        Log.d(TAG, "Found service name via ParcelUuid: $serviceName")
                    } catch (e: Exception) {
                        Log.d(TAG, "ParcelUuid service name extraction failed: ${e.message}")
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "ParcelUuid approach failed: ${e.message}")
        }
        
        // Approach 2: Try to get SDP records directly
        try {
            val deviceClass = device.javaClass
            val getSdpRecord = deviceClass.getDeclaredMethod("getSdpRecord", UUID::class.java)
            getSdpRecord.isAccessible = true
            val sdpRecord = getSdpRecord.invoke(device, uuid)
            
            if (sdpRecord != null) {
                val recordClass = sdpRecord.javaClass
                
                // Try to get channel
                var channel: Int? = null
                try {
                    val getChannel = recordClass.getDeclaredMethod("getChannel")
                    getChannel.isAccessible = true
                    channel = getChannel.invoke(sdpRecord) as? Int
                } catch (e: Exception) {
                    Log.d(TAG, "Channel extraction failed: ${e.message}")
                }
                
                // Try to get service name
                var serviceName: String? = null
                try {
                    val getServiceName = recordClass.getDeclaredMethod("getServiceName")
                    getServiceName.isAccessible = true
                    serviceName = getServiceName.invoke(sdpRecord) as? String
                } catch (e: Exception) {
                    try {
                        // Alternative: try "getName"
                        val getName = recordClass.getDeclaredMethod("getName")
                        getName.isAccessible = true
                        serviceName = getName.invoke(sdpRecord) as? String
                    } catch (e2: Exception) {
                        Log.d(TAG, "Service name extraction failed: ${e.message}")
                    }
                }
                
                if (channel != null && channel in 1..30) {
                    channels.add(Pair(channel, serviceName))
                    Log.d(TAG, "SDP reflection found channel $channel with name: ${serviceName ?: "N/A"}")
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "SDP record reflection failed: ${e.message}")
        }
        
        // Approach 3: Try BluetoothDevice.fetchUuidsWithSdp and wait for broadcast
        try {
            val fetchUuids = device.javaClass.getDeclaredMethod("fetchUuidsWithSdp")
            fetchUuids.isAccessible = true
            fetchUuids.invoke(device)
            // Note: This is asynchronous, results come via broadcast receiver
            Log.d(TAG, "Triggered fetchUuidsWithSdp for UUID $uuid")
        } catch (e: Exception) {
            Log.d(TAG, "fetchUuidsWithSdp failed: ${e.message}")
        }
        
        return channels
    }

    /**
     * Probes channels in parallel for faster discovery.
     * Uses coroutines to test multiple channels simultaneously with timeouts.
     */
    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_CONNECT])
    private fun probeChannelsParallel(
        device: BluetoothDevice, 
        uuid: UUID, 
        serviceName: String
    ): List<ChannelInfo> {
        val uuidString = uuid.toString().uppercase()
        val channelsToTest = getSmartChannelRange(uuidString)
        val results = mutableListOf<ChannelInfo>()
        
        Log.d(TAG, "Parallel probing channels $channelsToTest for $serviceName")
        
        val executor = Executors.newFixedThreadPool(MAX_PARALLEL_PROBES)
        val futures = mutableListOf<Future<ChannelInfo?>>()
        
        for (channel in channelsToTest) {
            val future = executor.submit(Callable {
                probeChannel(device, channel, serviceName)
            })
            futures.add(future)
        }
        
        // Collect results with timeout
        for (future in futures) {
            try {
                val result = future.get(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                if (result != null) {
                    results.add(result)
                    // Stop after finding 2 verified channels to save time
                    if (results.count { it.verified } >= 2) {
                        break
                    }
                }
            } catch (e: TimeoutException) {
                future.cancel(true)
            } catch (e: Exception) {
                Log.d(TAG, "Probe future failed: ${e.message}")
            }
        }
        
        executor.shutdownNow()
        
        return results
    }

    /**
     * Probes a single channel with timeout and attempts to get channel name.
     */
    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_CONNECT])
    private fun probeChannel(device: BluetoothDevice, channel: Int, serviceName: String): ChannelInfo? {
        try {
            val socket = createRfcommSocketToChannel(device, channel) ?: return null
            
            // Try to extract channel name from socket's remote device
            var channelName: String? = null
            try {
                // Attempt to get service record name
                val socketClass = socket.javaClass
                val getRemoteDevice = socketClass.getDeclaredMethod("getRemoteDevice")
                getRemoteDevice.isAccessible = true
                val remoteDevice = getRemoteDevice.invoke(socket) as? BluetoothDevice
                
                if (remoteDevice != null) {
                    // Try to get service name for this specific channel
                    channelName = extractServiceNameForChannel(remoteDevice, channel)
                }
            } catch (e: Exception) {
                Log.d(TAG, "Could not extract channel name: ${e.message}")
            }
            
            return try {
                // Attempt quick connection
                socket.connect()
                val info = ChannelInfo(
                    channel = channel,
                    serviceName = serviceName,
                    channelName = channelName,
                    discoveryMethod = DiscoveryMethod.PROBE_VERIFIED,
                    verified = true,
                    protocolDescriptor = "RFCOMM Channel $channel (connection verified)${if (channelName != null) " - $channelName" else ""}"
                )
                socket.close()
                Log.d(TAG, "✓ Channel $channel verified for $serviceName${if (channelName != null) " ($channelName)" else ""}")
                info
            } catch (e: Exception) {
                // Socket created but connection failed - still might be valid
                socket.close()
                Log.d(TAG, "⚠ Channel $channel socket created but connection failed for $serviceName")
                ChannelInfo(
                    channel = channel,
                    serviceName = serviceName,
                    channelName = channelName,
                    discoveryMethod = DiscoveryMethod.PROBE_SOCKET,
                    verified = false,
                    protocolDescriptor = "RFCOMM Channel $channel (socket created, not verified)${if (channelName != null) " - $channelName" else ""}"
                )
            }
        } catch (e: Exception) {
            Log.d(TAG, "✗ Channel $channel probe failed for $serviceName: ${e.message}")
            return null
        }
    }

    /**
     * Attempts to extract service name for a specific RFCOMM channel.
     * This tries various reflection approaches to get the actual service name.
     */
    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_CONNECT])
    private fun extractServiceNameForChannel(device: BluetoothDevice, channel: Int): String? {
        try {
            // Try to iterate through all UUIDs and find matching channel
            device.uuids?.forEach { parcelUuid ->
                try {
                    val deviceClass = device.javaClass
                    val getSdpRecord = deviceClass.getDeclaredMethod("getSdpRecord", UUID::class.java)
                    getSdpRecord.isAccessible = true
                    val sdpRecord = getSdpRecord.invoke(device, parcelUuid.uuid)
                    
                    if (sdpRecord != null) {
                        val recordClass = sdpRecord.javaClass
                        
                        // Check if this record's channel matches
                        try {
                            val getChannel = recordClass.getDeclaredMethod("getChannel")
                            getChannel.isAccessible = true
                            val recordChannel = getChannel.invoke(sdpRecord) as? Int
                            
                            if (recordChannel == channel) {
                                // Found matching channel, now get service name
                                try {
                                    val getServiceName = recordClass.getDeclaredMethod("getServiceName")
                                    getServiceName.isAccessible = true
                                    val serviceName = getServiceName.invoke(sdpRecord) as? String
                                    if (serviceName != null && serviceName.isNotEmpty()) {
                                        return serviceName
                                    }
                                } catch (e: Exception) {
                                    // Try alternative method names
                                    try {
                                        val getName = recordClass.getDeclaredMethod("getName")
                                        getName.isAccessible = true
                                        val serviceName = getName.invoke(sdpRecord) as? String
                                        if (serviceName != null && serviceName.isNotEmpty()) {
                                            return serviceName
                                        }
                                    } catch (e2: Exception) {
                                        // Continue searching
                                    }
                                }
                            }
                        } catch (e: Exception) {
                            // Continue to next UUID
                        }
                    }
                } catch (e: Exception) {
                    // Continue to next UUID
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "extractServiceNameForChannel failed: ${e.message}")
        }
        
        return null
    }

    /**
     * Gets smart channel ranges based on UUID to minimize probing time.
     */
    private fun getSmartChannelRange(uuid: String): List<Int> {
        return when (uuid) {
            "00001101-0000-1000-8000-00805F9B34FB" -> listOf(1, 2, 3, 4, 5, 6) // SPP
            "0000111E-0000-1000-8000-00805F9B34FB" -> listOf(6, 7, 1, 2) // Handsfree
            "00001108-0000-1000-8000-00805F9B34FB" -> listOf(1, 8, 9) // Headset
            "00001124-0000-1000-8000-00805F9B34FB" -> listOf(17, 19, 9, 10) // HID
            "00001106-0000-1000-8000-00805F9B34FB" -> listOf(9, 10, 11) // OBEX Push
            "00001105-0000-1000-8000-00805F9B34FB" -> listOf(10, 11, 12) // OBEX FTP
            else -> listOf(1, 2, 3, 4, 5) // Common channels
        }
    }

    /**
     * Returns suggested RFCOMM channels for known Bluetooth service UUIDs.
     */
    private fun getSuggestedChannelsForUuid(uuid: String): List<Int> {
        return when (uuid) {
            "00001101-0000-1000-8000-00805F9B34FB" -> listOf(1, 2, 3, 4, 5)
            "0000111E-0000-1000-8000-00805F9B34FB" -> listOf(6, 7)
            "00001108-0000-1000-8000-00805F9B34FB" -> listOf(1, 8)
            "00001124-0000-1000-8000-00805F9B34FB" -> listOf(17, 19)
            "00001106-0000-1000-8000-00805F9B34FB" -> listOf(9, 10)
            "00001105-0000-1000-8000-00805F9B34FB" -> listOf(10, 11)
            else -> listOf(1, 2)
        }
    }

    /**
     * Disconnects the current Bluetooth connection.
     *
     * This function checks if a connection is currently active. If it is,
     * it cancels the ongoing connection thread and sets it to null, effectively
     * closing the connection. If no connection is active, this function
     * does nothing.
     */
    fun disconnect() {
        if (isConnected()) {
            connectionThread?.cancel()
            connectionThread = null
        }
    }

    /**
     * Writes data to the connected Bluetooth device.
     *
     * This function attempts to send the provided byte array [data] to the remote device
     * through the active Bluetooth connection.
     *
     * @param data The [ByteArray] containing the data to be written.
     * @throws IOException if the device is not connected, or if an error occurs during the write operation.
     */
    @Throws(IOException::class)
    fun write(data: ByteArray) {
        if (!isConnected()) {
            throw IOException("not connected")
        }
        connectionThread!!.write(data)
    }

    /**
     * Callback for reading data.
     * This function is called when data is received from the connected Bluetooth device.
     * This method should handle the incoming data.
     *
     * @param data The byte array containing the received data.
     */
    protected abstract fun onRead(data: ByteArray)

    /**
     * Callback for disconnection.
     *
     * This method is called when the Bluetooth connection is terminated.
     *
     * @param byRemote `true` if the disconnection was initiated by the remote device,
     *                 `false` if it was initiated locally (e.g., by calling [disconnect]).
     */
    protected abstract fun onDisconnected(byRemote: Boolean)

    private inner class ConnectionThread(private val socket: BluetoothSocket) :
        Thread() {

        /**
         * A flag indicating whether a request to close the connection has been made.
         * This is used to signal the connection thread to terminate its operations gracefully.
         * It is marked as `@Volatile` to ensure that changes made by one thread are immediately
         * visible to other threads.
         */
        @Volatile
        var requestedClosing = false

        /**
         * This method is the main execution loop for the connection thread.
         * It continuously reads data from the input stream and calls the `onRead` callback
         * with the received data.
         * If an error occurs during reading or the connection is closed, the loop terminates.
         * Finally, it calls the `onDisconnected` callback and ensures resources are closed.
         */
        override fun run() {
            try {
                socket.inputStream.use { inputStream ->
                    socket.outputStream.use { _ ->
                        val buffer = ByteArray(1024)
                        var bytesRead: Int
                        while (!requestedClosing && !isInterrupted) {
                            try {
                                bytesRead = inputStream.read(buffer)
                                if (bytesRead < 0) { // End of stream reached
                                    Log.d(TAG, "Remote send EOF. Closing connection.")
                                    break
                                }
                                onRead(buffer.copyOf(bytesRead))
                            } catch (_: IOException) {
                                break
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                onDisconnected(!requestedClosing)
                requestedClosing = true
                closeResources()
            }
        }

        /**
         * Writes the given [bytes] to the output stream.
         *
         * This function will attempt to write the provided byte array to the connected Bluetooth socket's
         * output stream. If the connection is closing, this will log a warning and do nothing.
         *
         * @param bytes The [ByteArray] to be written to the output stream.
         */
        fun write(bytes: ByteArray) {
            if (requestedClosing || isInterrupted || !socket.isConnected) {
                Log.w(TAG, "Attempted to write while closing or disconnected.")
                return
            }
            try {
                socket.outputStream.write(bytes)
                socket.outputStream.flush()
            } catch (e: IOException) {
                Log.e(TAG, "Error during write in ConnectionThread", e)
            }
        }

        /**
         * Cancels the connection.
         *
         * If the connection is already closing, this method does nothing.
         *
         * This method should be called when the connection is no longer needed.
         */
        fun cancel() {
            if (requestedClosing) {
                return
            }
            requestedClosing = true
            interrupt()
            closeResources()
        }


        /**
         * Closes the resources associated with this connection thread.
         *
         * This method attempts to flush the output stream and then close the socket.
         * Any exceptions encountered during these operations are caught and logged,
         * but they do not prevent the subsequent cleanup steps.
         */
        private fun closeResources() {
            try { // Flush output buffers before closing
                socket.outputStream?.flush()
            } catch (_: Exception) { /* Ignored */ }

            try {
                socket.close()
                Log.d(TAG, "Bluetooth socket closed.")
            } catch (e: IOException) {
                Log.e(TAG, "Error closing socket in closeResources", e)
            } catch (e: Exception) {
                Log.e(TAG, "Unknown error during closeResources", e)
            }
        }
    }

}
