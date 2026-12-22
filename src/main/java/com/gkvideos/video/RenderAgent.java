package com.gkvideos.video;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.mcp.SyncMcpToolCallback;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.gkvideos.agent.AgentLoop;
import com.gkvideos.agent.ToolPolicy;
import com.gkvideos.config.GkProperties;
import com.gkvideos.config.LlmRouter;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;

/**
 * Records the player page through the Playwright MCP server. A model drives the browser
 * with a small allow-listed tool set; if it fails, the same tools are called in a fixed
 * order so a video is still produced.
 */
@Service
public class RenderAgent {

	private static final Logger log = LoggerFactory.getLogger(RenderAgent.class);

	static final String NAVIGATE = "browser_navigate";

	static final String START_VIDEO = "browser_start_video";

	static final String CLICK = "browser_click";

	static final String WAIT_FOR = "browser_wait_for";

	static final String STOP_VIDEO = "browser_stop_video";

	static final String CLOSE = "browser_close";

	private static final Set<String> RENDER_TOOLS = Set.of(NAVIGATE, START_VIDEO, CLICK, WAIT_FOR, STOP_VIDEO, CLOSE);

	private static final int MAX_WAIT_SECONDS = 30;

	private final ObjectProvider<List<McpSyncClient>> mcpClients;

	private final GkProperties props;

	private final LlmRouter router;

	private final AgentLoop agentLoop;

	public RenderAgent(ObjectProvider<List<McpSyncClient>> mcpClients, GkProperties props, LlmRouter router,
			AgentLoop agentLoop) {
		this.mcpClients = mcpClients;
		this.props = props;
		this.router = router;
		this.agentLoop = agentLoop;
	}

	public synchronized Path render(VideoJob job, Timeline timeline, Path jobDir) {
		McpSyncClient client = client();
		Path video = jobDir.resolve("raw.webm").toAbsolutePath().normalize();
		deleteIfExists(video);
		String url = props.publicBaseUrl() + "/player/index.html?job=" + job.id();
		int waitRounds = (int) Math.ceil((timeline.totalMs() / 1000.0 + 10) / MAX_WAIT_SECONDS);

		if (props.render().useAgent()) {
			boolean reachedEnd = false;
			try {
				reachedEnd = agentRender(client, job, url, video, waitRounds);
			}
			catch (RuntimeException ex) {
				log.warn("Render agent failed for job {}", job.id(), ex);
				job.progress("Render agent failed (" + ex.getMessage() + ")");
			}
			if (reachedEnd && videoReady(video)) {
				return video;
			}
			job.progress("Render agent did not finish the recording, using the fixed render steps");
			quietly(client, CLOSE, Map.of());
			deleteIfExists(video);
		}
		directRender(client, job, url, video, timeline);
		if (!videoReady(video)) {
			throw new IllegalStateException("Playwright did not save the recording to " + video);
		}
		return video;
	}

	/** Returns true only when a wait call saw the end marker, i.e. the whole quiz was recorded. */
	private boolean agentRender(McpSyncClient client, VideoJob job, String url, Path video, int waitRounds) {
		Map<String, McpSchema.Tool> available = client.listTools().tools().stream()
			.filter(tool -> RENDER_TOOLS.contains(tool.name()))
			.collect(Collectors.toMap(McpSchema.Tool::name, tool -> tool));
		if (!available.keySet().containsAll(RENDER_TOOLS)) {
			throw new IllegalStateException("Playwright MCP is missing tools; found " + available.keySet()
					+ ". Start it with --caps=devtools");
		}
		List<ToolCallback> tools = available.values().stream()
			.map(tool -> (ToolCallback) SyncMcpToolCallback.builder().mcpClient(client).tool(tool)
				.prefixedToolName(tool.name()).build())
			.toList();

		String system = """
				You operate a headless browser to record a quiz video. Use only the provided tools.
				Do these steps in order, one tool call at a time:
				1. browser_navigate to the exact url given.
				2. browser_start_video with filename set to the exact path given and size {"width": %d, "height": %d}.
				3. browser_click with target "#start" and element "Start button".
				4. browser_wait_for with text "%s" and time 30. If it times out, call it again until the text appears.
				5. browser_stop_video.
				6. browser_close.
				Then reply with the single word DONE.""".formatted(props.render().width(), props.render().height(),
				Timeline.END_MARKER);
		String user = "url: " + url + "\nfilename: " + video;

		AgentLoop.AgentResult result = router.callRoute("render", route -> {
			ToolPolicy policy = renderPolicy(url, video, waitRounds);
			AgentLoop.AgentResult run = agentLoop.run("render", route.model(),
					List.of(new SystemMessage(system), new UserMessage(user)), tools, policy, job::progress);
			if (policy.callCount(START_VIDEO) > 0 && policy.callCount(STOP_VIDEO) == 0) {
				quietly(client, STOP_VIDEO, Map.of());
			}
			if (policy.callCount(CLOSE) == 0) {
				quietly(client, CLOSE, Map.of());
			}
			return run;
		});
		boolean reachedEnd = result.calls().stream()
			.anyMatch(call -> WAIT_FOR.equals(call.tool()) && call.allowed() && succeeded(call.result()));
		log.info("Render agent finished job {} in {} steps (limit reached: {}, end marker seen: {})", job.id(),
				result.steps(), result.limitReached(), reachedEnd);
		return reachedEnd;
	}

	private static boolean succeeded(String toolResult) {
		return toolResult != null && !toolResult.startsWith("ERROR") && !toolResult.contains("### Error");
	}

	private ToolPolicy renderPolicy(String url, Path video, int waitRounds) {
		return ToolPolicy.builder()
			.allow(NAVIGATE, 2, args -> url.equals(args.path("url").asString("")) ? null : "url must be exactly " + url)
			.allow(START_VIDEO, 1, args -> {
				String filename = args.path("filename").asString("");
				return !filename.isBlank() && Path.of(filename).toAbsolutePath().normalize().equals(video) ? null
						: "filename must be exactly " + video;
			})
			.allow(CLICK, 2, args -> "#start".equals(args.path("target").asString("")) ? null : "target must be #start")
			.allowRepeatable(WAIT_FOR, waitRounds + 3, args -> {
				if (!Timeline.END_MARKER.equals(args.path("text").asString(""))) {
					return "text must be " + Timeline.END_MARKER;
				}
				return args.path("time").asDouble(MAX_WAIT_SECONDS) > MAX_WAIT_SECONDS ? "time must be at most 30" : null;
			})
			.allow(STOP_VIDEO, 1, ToolPolicy.ArgValidator.ANY)
			.allow(CLOSE, 1, ToolPolicy.ArgValidator.ANY)
			.after(START_VIDEO, NAVIGATE)
			.after(CLICK, START_VIDEO)
			.after(WAIT_FOR, CLICK)
			.after(STOP_VIDEO, WAIT_FOR)
			.maxSteps(8 + waitRounds)
			.maxResultChars(1500)
			.build();
	}

	private void directRender(McpSyncClient client, VideoJob job, String url, Path video, Timeline timeline) {
		job.progress("Recording the video with fixed browser steps");
		call(client, NAVIGATE, Map.of("url", url));
		call(client, START_VIDEO, Map.of("filename", video.toString(), "size",
				Map.of("width", props.render().width(), "height", props.render().height())));
		call(client, CLICK, Map.of("target", "#start", "element", "Start button"));
		long deadline = System.currentTimeMillis() + timeline.totalMs() + 60_000;
		boolean finished = false;
		while (!finished && System.currentTimeMillis() < deadline) {
			McpSchema.CallToolResult result = client
				.callTool(new McpSchema.CallToolRequest(WAIT_FOR, Map.of("text", Timeline.END_MARKER, "time", 30)));
			finished = !Boolean.TRUE.equals(result.isError());
		}
		call(client, STOP_VIDEO, Map.of());
		quietly(client, CLOSE, Map.of());
		if (!finished) {
			throw new IllegalStateException("The player did not reach the end marker in time");
		}
	}

	private McpSyncClient client() {
		List<McpSyncClient> clients = mcpClients.getIfAvailable(List::of);
		if (clients.isEmpty()) {
			throw new IllegalStateException("No MCP client configured; check spring.ai.mcp.client.stdio.connections");
		}
		McpSyncClient client = clients.get(0);
		if (!client.isInitialized()) {
			log.info("Starting the Playwright MCP server");
			client.initialize();
		}
		return client;
	}

	private static String call(McpSyncClient client, String tool, Map<String, Object> args) {
		McpSchema.CallToolResult result = client.callTool(new McpSchema.CallToolRequest(tool, args));
		String text = text(result);
		if (Boolean.TRUE.equals(result.isError())) {
			throw new IllegalStateException(tool + " failed: " + text);
		}
		log.info("{} -> {}", tool, text.length() > 200 ? text.substring(0, 200) + "..." : text);
		return text;
	}

	private static void quietly(McpSyncClient client, String tool, Map<String, Object> args) {
		try {
			client.callTool(new McpSchema.CallToolRequest(tool, args));
		}
		catch (RuntimeException ex) {
			log.debug("{} failed: {}", tool, ex.getMessage());
		}
	}

	private static String text(McpSchema.CallToolResult result) {
		if (result.content() == null) {
			return "";
		}
		return result.content().stream()
			.filter(McpSchema.TextContent.class::isInstance)
			.map(content -> ((McpSchema.TextContent) content).text())
			.collect(Collectors.joining("\n"));
	}

	private static boolean videoReady(Path video) {
		for (int i = 0; i < 30; i++) {
			try {
				if (Files.exists(video) && Files.size(video) > 0) {
					long size = Files.size(video);
					Thread.sleep(500);
					if (Files.size(video) == size) {
						return true;
					}
				}
				else {
					Thread.sleep(500);
				}
			}
			catch (IOException ex) {
				return false;
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				return false;
			}
		}
		return false;
	}

	private static void deleteIfExists(Path file) {
		try {
			Files.deleteIfExists(file);
		}
		catch (IOException ex) {
			log.warn("Could not delete {}: {}", file, ex.getMessage());
		}
	}

}
