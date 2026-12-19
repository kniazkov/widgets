/*
 * Copyright (c) 2026 Ivan Kniazkov
 */

// Each runtime factory owns these variables, its widget registry and upload scheduler.
// The runtime carries its own stamp: an old factory cannot borrow a new transport's identity.
const widgetsRuntimeBuild = "__WIDGETS_BUILD__";
function clientBuildIdentity() {
    return typeof widgetsClientBuild === "string" && widgetsRuntimeBuild === widgetsClientBuild
        ? widgetsRuntimeBuild
        : "mixed-bundle";
}

const pageContext = typeof page === "undefined" ? null : page;
let pendingPageScroll = null;
let pageScrollHighlight = null;
const pageLinks = new Map();

function setPageLink(update) {
    if (
        !validUpdateWidgetId(update.widget) ||
        typeof update.highlight !== "boolean" ||
        typeof update.remove !== "boolean" ||
        typeof update.href !== "string" ||
        update.href.length > 4096 ||
        !update.href.startsWith("/") ||
        update.href.startsWith("//")
    )
        return false;
    const url = new URL(update.href, window.location.origin);
    if (
        url.origin !== window.location.origin ||
        !url.search ||
        url.hash ||
        update.href !== url.pathname + url.search
    )
        return false;
    if (update.remove) pageLinks.delete(update.href);
    else pageLinks.set(update.href, { widget: update.widget, highlight: update.highlight });
    return true;
}

function removeWidgetPageLinks(ids) {
    for (const [href, link] of pageLinks) {
        if (ids.has(link.widget)) pageLinks.delete(href);
    }
}

function followPageLink(href, beforeReveal) {
    if (!pageContext?.isActive()) return false;
    const request = pageLinks.get(href);
    if (!request || !mountedPageScrollTarget(request)) return false;
    beforeReveal();
    pendingPageScroll = request;
    flushPageScroll(true);
    return true;
}

function queuePageScroll(update) {
    if (!validUpdateWidgetId(update.widget) || typeof update.highlight !== "boolean") return false;
    // A sequence is accepted only once, even if the enclosing batch is delivered again.
    // Keep the latest request through split snapshots, but never queue it for a hidden page.
    if (pageContext?.isActive()) pendingPageScroll = update;
    return true;
}

function flushPageScroll(allowed) {
    const request = pendingPageScroll;
    pendingPageScroll = null;
    if (!request || !allowed || !pageContext.isActive()) return;
    const target = mountedPageScrollTarget(request);
    if (!target) return;
    cancelPageTail();
    pageContext.beforeScroll();
    target.scrollIntoView({ block: "nearest", inline: "nearest", behavior: "instant" });
    pageScrollHighlight?.cancel();
    // The animation affects presentation only and never writes a stale style back to the model.
    if (!request.highlight || !target.animate) {
        pageScrollHighlight = null;
        return;
    }
    const outline = { outline: "3px solid #2f81f7", outlineOffset: "-3px" };
    const animation = target.animate([outline, outline], { duration: 1000 });
    pageScrollHighlight = animation;
    animation.onfinish = () => {
        if (pageScrollHighlight === animation) pageScrollHighlight = null;
    };
}

function mountedPageScrollTarget(request) {
    const target = widgets[request.widget];
    if (
        !target?.isConnected ||
        !pageContext.root.contains(target) ||
        target.closest("[hidden], [inert]") ||
        !target.getClientRects().length
    )
        return null;
    return target;
}

function cancelPageScroll() {
    cancelPageTail();
    pendingPageScroll = null;
    pageScrollHighlight?.cancel();
    pageScrollHighlight = null;
}

const tabContext = pageContext?.tab || { id: null };
let clientDisposed = false;
let clientId = null;
let serverId = null;
let updateEpoch = null;
let channelToken = null;
let browserId = null;
const period = 2500;
let mainCycleTask = null;
let pushChannel = null;
let clientCreationInProgress = false;
let clientCreationRetryTask = null;
let clientCreationRetry = null;
let clientCreationFailures = 0;

function resumeOnline() {
    if (clientDisposed || clientFailed) return;
    if (clientCreationRetry) {
        const retry = clientCreationRetry;
        clearTimeout(clientCreationRetryTask);
        retry();
    } else {
        resumeSynchronizationOnline();
    }
}

window.addEventListener("online", resumeOnline);

function stopClientRecovery() {
    cancelPageScroll();
    disposeBeep();
    pushChannel?.dispose();
    pushChannel = null;
    window.removeEventListener("online", resumeOnline);
    mainCycleTask?.dispose();
    mainCycleTask = null;
    clearTimeout(clientCreationRetryTask);
    clientCreationRetryTask = null;
    clientCreationRetry = null;
    cancelSynchronization();
    if (typeof disposeUploads === "function") disposeUploads();
}

// Always attach the credentials of this runtime, including cleanup of a late creation.
function sendClientRequest(query, callback, method, files, channel) {
    if (query.action === "synchronize" && !files && !channel && pushChannel) {
        return pushChannel.send(query, callback);
    }
    sendRequest(
        query,
        callback,
        method,
        files,
        channel || { token: channelToken, epoch: serverId, updateEpoch }
    );
}

function initClient(sessionId, address, data) {
    browserId = localStorage.getItem("browserId");
    if (!browserId) {
        browserId = sessionId;
        localStorage.setItem("browserId", browserId);
    }
    if (!pageContext) {
        window.addEventListener("beforeunload", function () {
            if (clientId != null) {
                sendClientRequest({
                    action: "kill",
                    client: clientId
                });
            }
        });
    }
    startClient(address, data);
}

function retryClientCreation(address, data) {
    if (clientDisposed || clientFailed || clientCreationRetryTask !== null) return;
    clientCreationRetry = () => {
        clientCreationRetry = null;
        clientCreationRetryTask = null;
        startClient(address, data);
    };
    clientCreationRetryTask = setTimeout(
        clientCreationRetry,
        transportRetryDelay(++clientCreationFailures)
    );
}

function startClient(address, data) {
    if (
        clientDisposed ||
        clientFailed ||
        clientId != null ||
        clientCreationInProgress ||
        clientCreationRetryTask !== null
    ) {
        return;
    }
    if (navigator.onLine === false) {
        recordRequestFailure();
        retryClientCreation(address, data);
        return;
    }
    clientCreationInProgress = true;
    const request = { ...data };
    request.action = "new instance";
    request.address = address;
    request.browserId = browserId;
    request.mobile = isMobileDevice();
    request.clientBuild = clientBuildIdentity();
    request.updateVersion = updateStreamVersion;
    request.updateCapability = updateStreamCapability;
    // Query parameters must never select a context, including during retries.
    delete request.tabId;
    if (tabContext.id) {
        request.tabId = tabContext.id;
    }
    sendRequest(
        request,
        function (data) {
            clientCreationInProgress = false;
            if (data == null) {
                recordRequestFailure();
                retryClientCreation(address, request);
                return;
            }
            if (clientFailed) return;
            let json;
            if (clientDisposed) {
                try {
                    json = JSON.parse(data);
                } catch {
                    return;
                }
            } else {
                json = readProtocolResponse(data);
            }
            if (!json) return;
            if (clientDisposed) {
                if (typeof json.id === "string") {
                    sendClientRequest({ action: "kill", client: json.id }, null, "post", null, {
                        token: json.channelToken,
                        epoch: json.serverId
                    });
                }
                return;
            }
            if (json.tabContextExpired === true) {
                if (pageContext?.resetTab) {
                    pageContext.resetTab();
                } else {
                    tabContext.id = null;
                    retryClientCreation(address, request);
                }
                return;
            }
            if (responseHasClientError(json)) {
                return;
            }
            if (
                typeof json.id !== "string" ||
                typeof json.serverId !== "string" ||
                typeof json.channelToken !== "string" ||
                json.updateVersion !== updateStreamVersion ||
                json.updateCapability !== updateStreamCapability ||
                typeof json.updateEpoch !== "string" ||
                json.updateEpoch.length === 0
            ) {
                showUpdateProtocolError();
                return;
            }
            if (typeof json.tabId === "string") {
                if (tabContext.id && tabContext.id !== json.tabId) {
                    // A concurrent initial navigation already established the document's context.
                    sendClientRequest({ action: "kill", client: json.id }, null, "post", null, {
                        token: json.channelToken,
                        epoch: json.serverId
                    });
                    retryClientCreation(address, request);
                    return;
                }
                tabContext.id = json.tabId;
            }
            if (json.publicDocument) pageContext?.publicDocument?.(json.publicDocument);
            clientCreationFailures = 0;
            clearSessionRefreshAttempt();
            recordRequestSuccess();
            clientId = json.id;
            serverId = json.serverId;
            channelToken = json.channelToken;
            updateEpoch = json.updateEpoch;
            lastAppliedUpdateSequence = 0;
            configureEventBatches(json.eventBatchCount, json.eventBatchBytes);
            log("Client created, id: " + clientId + ".");
            tabContext.polling ||= createPollingCoordinator();
            const maximum = Number.isFinite(json.pollingMaxDelay)
                ? Math.max(1, Math.min(30000, json.pollingMaxDelay))
                : period;
            mainCycleTask = tabContext.polling.register(
                mainCycle,
                () => !pageContext || pageContext.isActive?.() !== false,
                maximum
            );
            if (typeof registerPushChannel === "function") {
                pushChannel = registerPushChannel(
                    json,
                    clientId,
                    () => ({ token: channelToken, epoch: serverId, updateEpoch }),
                    () => {
                        pushDirty = true;
                        sendSynchronizeRequest();
                    }
                );
            }
            mainCycle();
        },
        "post"
    );
}

function mainCycle(force = false) {
    if (pageContext) {
        const overlay = pageContext.root.querySelector(
            "#" + clientErrorOverlayId + ", #" + connectionOverlayId
        );
        if (overlay) {
            pageContext.failure(overlay);
        }
    }
    if (clientFailed) {
        return;
    }
    if (force || !pushChannel?.available()) sendSynchronizeRequest();
}

// Disposed runtimes cannot send events, retry uploads or apply late responses.
function disposeClient() {
    if (clientDisposed) return;
    clientDisposed = true;
    stopClientRecovery();
    disposeCountdowns();
    disposeQrScanners();
    disposeAllWidgets();
    mainCycleTask?.dispose();
    mainCycleTask = null;
    if (clientId != null) {
        sendClientRequest({ action: "kill", client: clientId });
    }
}

function clearPageCache() {
    if (pageContext) {
        pageContext.clearCache();
    }
    return true;
}

function reset() {
    log("The server initiated the client reset.");
    if (pageContext) {
        pageContext.clearCache();
        pageContext.expire();
        return true;
    }
    pushChannel?.dispose();
    pushChannel = null;
    clientId = null;
    channelToken = null;
    mainCycleTask?.dispose();
    mainCycleTask = null;
    disposeAllWidgets();
    startClient();
    return true;
}

function goToPage(data) {
    const href = data.href;
    if (typeof href == "string") {
        log("The server initiated a switch to another page: '" + href + "'.");
        if (pageContext) {
            pageContext.navigate(href, data.replace === true);
        } else if (data.replace === true) {
            window.location.replace(href);
        } else {
            window.location.href = href;
        }
    }
    return true;
}

function openPageInNewTab(data) {
    const href = data.href;
    if (typeof href == "string") {
        log("The server opened a new tab: '" + href + "'.");
        window.open(href, "_blank", "noopener");
    }
    return true;
}

function downloadFile(data) {
    if (
        typeof data.name !== "string" ||
        !/^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$/.test(data.name) ||
        typeof data.contentType !== "string" ||
        !/^[a-z0-9][a-z0-9.+-]*\/[a-z0-9][a-z0-9.+-]*$/.test(data.contentType) ||
        typeof data.content !== "string" ||
        data.content.length > 6990508
    ) {
        return false;
    }
    let decoded;
    try {
        decoded = atob(data.content);
    } catch {
        return false;
    }
    if (!decoded.length || decoded.length > 5 * 1024 * 1024) return false;
    const bytes = Uint8Array.from(decoded, char => char.charCodeAt(0));
    const url = URL.createObjectURL(new Blob([bytes], { type: data.contentType }));
    const link = document.createElement("a");
    link.href = url;
    link.download = data.name;
    link.hidden = true;
    document.body.appendChild(link);
    try {
        link.click();
    } finally {
        link.remove();
        setTimeout(() => URL.revokeObjectURL(url), 60000);
    }
    return true;
}
