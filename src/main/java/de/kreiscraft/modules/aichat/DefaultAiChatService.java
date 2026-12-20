package de.kreiscraft.modules.aichat;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import de.kreiscraft.core.message.MessageService;
import de.kreiscraft.core.scheduler.Scheduler;
import de.kreiscraft.platform.PaperPlatform;
import de.kreiscraft.shared.chat.ChatBridge;
import de.kreiscraft.shared.chat.ChatBridgeEvent;
import de.kreiscraft.shared.chat.ChatSource;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

public final class DefaultAiChatService implements AiChatService {

    private static final Logger LOGGER = Logger.getLogger(DefaultAiChatService.class.getName());
    private static final DateTimeFormatter TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final PlainTextComponentSerializer PLAIN_TEXT = PlainTextComponentSerializer.plainText();

    private final Scheduler scheduler;
    private final MessageService messages;
    private final PaperPlatform platform;
    private final Supplier<AiChatConfig> config;
    private final ChatBridge chatBridge;
    private final AiUsageService usage;

    private final ArrayDeque<MinecraftChatMessage> chatHistory;
    private final OpenRouterClient openRouterClient;

    public DefaultAiChatService(
            Scheduler scheduler,
            MessageService messages,
            PaperPlatform platform,
            Supplier<AiChatConfig> config,
            ChatBridge chatBridge) {
        this(scheduler, messages, platform, config, chatBridge, null);
    }

    public DefaultAiChatService(
            Scheduler scheduler,
            MessageService messages,
            PaperPlatform platform,
            Supplier<AiChatConfig> config,
            ChatBridge chatBridge,
            AiUsageService usage) {
        this.scheduler = scheduler;
        this.messages = messages;
        this.platform = platform;
        this.config = config;
        this.chatBridge = chatBridge;
        this.usage = usage;

        this.chatHistory = new ArrayDeque<>();
        this.openRouterClient = new OpenRouterClient(() -> config.get().apiKey());
    }

    @Override
    public synchronized void chatMessage(MinecraftChatMessage message) {
        Objects.requireNonNull(message);
        int limit = config.get().contextMsgCount();
        if (limit <= 0) {
            chatHistory.clear();
            return;
        }
        while (chatHistory.size() >= limit) {
            chatHistory.removeFirst();
        }
        chatHistory.addLast(message);
    }

    @Override
    public void aiRequest(MinecraftChatMessage request) {
        scheduler.runAsync(() -> {
            String response = generateResponse(request, formatMessage(request));
            scheduler.runOnMain(() -> sendResponse(response));
        });
    }

    /** One chat line, {@code [timestamp] [source] sender: content}, used for the prompt and the history. */
    static String formatMessage(MinecraftChatMessage message) {
        return "["
                + TIME_FORMATTER.format(message.timestamp())
                + "] ["
                + message.source()
                + "] "
                + message.senderName()
                + ": "
                + message.content();
    }

    synchronized String formatChatHistory() {
        if (chatHistory.isEmpty()) {
            return "<No recent chat history.>";
        }

        return chatHistory.stream()
                .map(DefaultAiChatService::formatMessage)
                .collect(Collectors.joining("\n"));
    }

    private String generateResponse(MinecraftChatMessage request, String userPrompt) {
        AiChatConfig currentConfig = config.get();
        String systemPrompt = systemPrompt(currentConfig);
        String response = "";
        try {
            OpenRouterResponse openRouterResponse =
                    openRouterClient.sendPrompt(currentConfig.apiKey(), currentConfig.model(),
                            userPrompt, systemPrompt);
            response = openRouterResponse.content();
            if (usage != null && request.senderId() != null) {
                usage.recordSuccess(request.senderId(), request.senderName(), openRouterResponse);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOGGER.log(Level.WARNING, "AI request interrupted", e);
            recordFailure(request);
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "AI request failed", e);
            recordFailure(request);
        }

        return response;
    }

    private void recordFailure(MinecraftChatMessage request) {
        if (usage != null && request.senderId() != null) {
            usage.recordFailure(request.senderId(), request.senderName());
        }
    }

    String systemPrompt() {
        return systemPrompt(config.get());
    }

    private String systemPrompt(AiChatConfig currentConfig) {
        TagResolver placeholders = TagResolver.builder()
                .resolver(TagResolver.resolver(
                        "ai-trigger", Tag.selfClosingInserting(Component.text(currentConfig.aiTrigger()))))
                .resolver(TagResolver.resolver(
                        "always-supported-players",
                        Tag.selfClosingInserting(
                                Component.text(String.join(", ", currentConfig.alwaysSupportedPlayers())))))
                .resolver(TagResolver.resolver(
                        "chat-history", Tag.selfClosingInserting(Component.text(formatChatHistory()))))
                .build();
        return PLAIN_TEXT.serialize(MINI_MESSAGE.deserialize(currentConfig.systemPrompt(), placeholders));
    }

    void sendResponse(String response) {
        if (response.isBlank()) {
            return;
        }

        Component rendered = responseComponent(response);
        platform.server().sendMessage(rendered);
        chatBridge.publish(new ChatBridgeEvent(
                ChatSource.AI, null, "AI", null, rendered, response, Instant.now()));
    }

    private Component responseComponent(String response) {
        TagResolver placeholders = TagResolver.builder()
                .resolver(TagResolver.resolver("prefix", Tag.selfClosingInserting(messages.render("prefix"))))
                .resolver(TagResolver.resolver("content", Tag.selfClosingInserting(Component.text(response))))
                .build();
        return MINI_MESSAGE.deserialize(config.get().responseFormat(), placeholders);
    }
}
