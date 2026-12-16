/*
 * Copyright (c) 2025 Ivan Kniazkov
 */
package com.kniazkov.widgets.base;

import com.kniazkov.json.JsonElement;
import com.kniazkov.json.JsonObject;

import java.net.InetAddress;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Action handler that creates a new client instance.
 * This handler is triggered when the client requests a new page session.
 * It creates a new {@link Client}, logs the creation, and returns its unique ID.
 */
final class CreateClient extends ActionHandler {
    /**
     * Logger.
     */
    private static final Logger LOGGER = Logger.getLogger(Application.class.getName());

    /**
     * Current page creation request's transport peer. Never derived from the form payload.
     */
    private final Optional<InetAddress> remoteAddress;

    /**
     * Constructs a new instance handler.
     *
     * @param application the application instance
     */
    CreateClient(final Application application) {
        this(application, null, Optional.empty());
    }

    /**
     * @param application owning application
     * @param access verified transport credentials
     * @param remoteAddress direct HTTP peer from the current request
     */
    CreateClient(final Application application, final ChannelAccess access,
            final Optional<InetAddress> remoteAddress) {
        super(application, access);
        this.remoteAddress = remoteAddress;
    }

    @Override
    JsonElement process(final Map<String, String> data) {
        final String address = data.get("address");
        final String browserId = data.get("browserId");
        final String mobile = data.get("mobile");
        if (address == null || browserId == null
                || (!"true".equals(mobile) && !"false".equals(mobile))) {
            return invalidRequest();
        }

        final UUID parsedBrowserId;
        try {
            parsedBrowserId = UUID.fromString(browserId);
        } catch (final IllegalArgumentException error) {
            return invalidRequest();
        }

        if (this.access != null && (!UpdateStream.VERSION.equals(data.get("updateVersion"))
                || !UpdateStream.CAPABILITY.equals(data.get("updateCapability")))) {
            return UpdateStream.mismatch();
        }

        if (this.access != null && !ReleaseInfo.buildId().equals(data.get("clientBuild"))) {
            return ReleaseInfo.mismatch();
        }

        /*
         * Prepare a collection of parameters that are passed through the address line
         */
        final Map<String, String> parameters = new TreeMap<>(data);
        parameters.remove("action");
        parameters.remove("address");
        parameters.remove("browserId");
        parameters.remove("mobile");
        parameters.remove("tabId");
        parameters.remove("channelToken");
        parameters.remove("serverId");
        parameters.remove("csrfToken");
        parameters.remove("updateVersion");
        parameters.remove("updateCapability");
        parameters.remove("updateEpoch");
        parameters.remove("clientBuild");

        /*
         * Prepare a container for request-specific settings passed to a page
         */
        final PageContext context = new PageContext(this.remoteAddress);
        context.browserId = parsedBrowserId;
        context.browserSession = this.access == null ? null : this.access.session;
        if (context.browserSession != null && !context.browserSession.touch()) {
            throw new ProtocolAccessException(true);
        }
        context.tabContext = this.application.resolveTab(
            parsedBrowserId, data.get("tabId"), context.browserSession, this.remoteAddress);
        if (context.tabContext == null) {
            final JsonObject expired = new JsonObject();
            expired.addBoolean("result", false);
            expired.addBoolean("tabContextExpired", true);
            expired.addString("serverId", this.application.getServerId().toString());
            return expired;
        }
        context.mobile = Boolean.parseBoolean(mobile);
        context.parameters = Collections.unmodifiableMap(parameters);

        /*
         * Create a new client and obtain its ID
         */
        String id = this.application.createClient(
            address,
            context
        ).toString();

        /*
         * Build a response JSON object with the new client ID
         */
        JsonObject obj = new JsonObject();
        obj.addString("id", id);
        obj.addString("clientBuild", ReleaseInfo.buildId());
        obj.addString("releaseVersion", ReleaseInfo.version());
        context.publicDocument.ifPresent(document ->
            obj.addElement("publicDocument", document.json()));
        obj.addString("channelToken", this.application.channelToken(
            com.kniazkov.widgets.common.RMId.parse(id)));
        obj.addString("tabId", context.tabContext.getId().toString());
        obj.addString("serverId", this.application.getServerId().toString());
        obj.addNumber("pollingMaxDelay", this.application.pollingMaxDelay());
        final PushService push = this.application.pushServer();
        if (push != null) {
            obj.addString("pushPath", StreamServer.PATH);
            obj.addNumber("pushMessageBytes", push.messageBytes());
        }
        obj.addString("updateVersion", UpdateStream.VERSION);
        obj.addString("updateCapability", UpdateStream.CAPABILITY);
        obj.addNumber("eventBatchCount", this.application.protocolLimits().eventsPerBatch());
        obj.addNumber("eventBatchBytes", this.application.protocolLimits().eventBytesPerBatch());
        obj.addString("updateEpoch", this.application.updateEpoch(
            com.kniazkov.widgets.common.RMId.parse(id)));

        /*
         * Log creation for debugging or monitoring
         */
        LOGGER.info("Client " + id + " has been created.");

        return obj;
    }

    /**
     * Builds a protocol response for malformed client-creation requests.
     *
     * @return explicit error response
     */
    private static JsonElement invalidRequest() {
        final JsonObject obj = new JsonObject();
        obj.addBoolean("result", false);
        obj.addString("error", "Invalid new instance request.");
        return obj;
    }
}
