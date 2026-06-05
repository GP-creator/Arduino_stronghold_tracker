package com.example.stronghold;

import com.fazecast.jSerialComm.SerialPort;
import com.fazecast.jSerialComm.SerialPortInvalidPortException;

import java.nio.charset.StandardCharsets;

import com.example.stronghold.TrackingManager.State;

import static com.example.stronghold.StrongholdTrackerMod.LOGGER;

/**
 * Owns the serial port and pushes the latest {@link SerialSnapshot} to the Arduino at 5 Hz
 * from a dedicated daemon thread. The port is opened once and held open.
 */
public final class SerialService {

	private static final int SEND_INTERVAL_MS = 200; // 5 Hz

	private SerialPort port;
	private Thread thread;
	private volatile boolean running = false;
	private volatile SerialSnapshot latest = SerialSnapshot.IDLE;

	/** Open the port and start sending. Failures are logged, not thrown â€” the mod still runs. */
	public void start(String portName) {
		try {
			port = SerialPort.getCommPort(portName);
		} catch (SerialPortInvalidPortException e) {
			LOGGER.error("serial port '{}' is not a valid port name; serial output disabled. "
					+ "Edit config/stronghold_tracker.json.", portName);
			port = null;
			return;
		}

		port.setComPortParameters(9600, 8, SerialPort.ONE_STOP_BIT, SerialPort.NO_PARITY); // 9600 8N1
		port.setFlowControl(SerialPort.FLOW_CONTROL_DISABLED);
		port.setComPortTimeouts(SerialPort.TIMEOUT_WRITE_BLOCKING, 0, 1000);

		if (!port.openPort()) {
			LOGGER.error("could not open serial port '{}'; serial output disabled. "
					+ "Check the port exists and isn't in use (e.g. by the Arduino IDE Serial Monitor).", portName);
			port = null;
			return;
		}

		LOGGER.info("opened serial port '{}' (9600 8N1, no flow control), sending at 5 Hz", portName);

		running = true;
		thread = new Thread(this::loop, "stronghold-serial");
		thread.setDaemon(true);
		thread.start();
	}

	/** Called from the server tick thread; cheap volatile write. */
	public void updateSnapshot(SerialSnapshot snap) {
		this.latest = snap;
	}

	private void loop() {
		State lastLoggedState = null;
		while (running) {
			SerialPort p = port;
			SerialSnapshot snap = latest;
			if (p != null && p.isOpen()) {
				String line = snap.toLine();

				// Log on each state transition so the protocol can be verified without a serial monitor.
				if (snap.state() != lastLoggedState) {
					LOGGER.info("serial -> {}", line.trim());
					lastLoggedState = snap.state();
				}

				byte[] bytes = line.getBytes(StandardCharsets.US_ASCII);
				p.writeBytes(bytes, bytes.length);
			}

			try {
				Thread.sleep(SEND_INTERVAL_MS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			}
		}
	}

	/** Stop sending and close the port. Safe to call from a JVM shutdown hook. */
	public void stop() {
		running = false;
		if (thread != null) {
			thread.interrupt();
		}
		if (port != null && port.isOpen()) {
			port.closePort();
			LOGGER.info("closed serial port");
		}
	}
}
