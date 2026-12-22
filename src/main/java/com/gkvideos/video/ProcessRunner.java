package com.gkvideos.video;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

final class ProcessRunner {

	private ProcessRunner() {
	}

	/** Runs a command without a shell and returns its combined output; fails on non-zero exit. */
	static String run(List<String> command, Duration timeout) {
		try {
			Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
			process.getOutputStream().close();
			StringBuilder output = new StringBuilder();
			Thread reader = Thread.ofVirtual().start(() -> {
				try {
					output.append(new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
				}
				catch (IOException ignored) {
				}
			});
			if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
				process.destroyForcibly();
				throw new IllegalStateException("Timed out after " + timeout + ": " + command.get(0));
			}
			reader.join(5000);
			if (process.exitValue() != 0) {
				String tail = output.length() > 1500 ? output.substring(output.length() - 1500) : output.toString();
				throw new IllegalStateException(command.get(0) + " exited with " + process.exitValue() + ": " + tail);
			}
			return output.toString();
		}
		catch (IOException ex) {
			throw new IllegalStateException("Could not run " + command.get(0) + ": " + ex.getMessage(), ex);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while running " + command.get(0), ex);
		}
	}

}
