/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import im.vector.app.features.analytics.plan.PinUnpinAction
import io.element.android.appconfig.MessageComposerConfig
import io.element.android.features.messages.api.timeline.HtmlConverterProvider
import io.element.android.features.messages.impl.actionlist.ActionListEvents
import io.element.android.features.messages.impl.actionlist.ActionListState
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction
import io.element.android.features.messages.impl.crypto.historyvisible.HistoryVisibleState
import io.element.android.features.messages.impl.crypto.identity.IdentityChangeState
import io.element.android.features.messages.impl.link.LinkState
import io.element.android.features.messages.impl.messagecomposer.MessageComposerEvent
import io.element.android.features.messages.impl.messagecomposer.MessageComposerState
import io.element.android.features.messages.impl.pinned.banner.PinnedMessagesBannerState
import io.element.android.features.messages.impl.timeline.MarkAsFullyRead
import io.element.android.features.messages.impl.timeline.TimelineController
import io.element.android.features.messages.impl.timeline.TimelineEvents
import io.element.android.features.messages.impl.timeline.TimelineState
import io.element.android.features.messages.impl.timeline.components.customreaction.CustomReactionState
import io.element.android.features.messages.impl.timeline.components.reactionsummary.ReactionSummaryState
import io.element.android.features.messages.impl.timeline.components.receipt.bottomsheet.ReadReceiptBottomSheetState
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemThreadInfo
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContentWithAttachment
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemPollContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemStateContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextBasedContent
import io.element.android.features.messages.impl.timeline.protection.TimelineProtectionState
import io.element.android.features.messages.impl.voicemessages.composer.DefaultVoiceMessageComposerPresenter
import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.features.roommembermoderation.api.RoomMemberModerationEvents
import io.element.android.features.roommembermoderation.api.RoomMemberModerationState
import io.element.android.libraries.androidutils.clipboard.ClipboardHelper
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.flatMap
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.designsystem.utils.snackbar.collectSnackbarMessageAsState
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.featureflag.api.FeatureFlags
import io.element.android.libraries.matrix.api.core.toThreadId
import io.element.android.libraries.matrix.api.encryption.EncryptionService
import io.element.android.libraries.matrix.api.encryption.identity.IdentityState
import io.element.android.libraries.matrix.api.permalink.PermalinkParser
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomInfo
import io.element.android.libraries.matrix.api.room.RoomMembersState
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.room.isDm
import io.element.android.libraries.matrix.api.room.powerlevels.permissionsAsState
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.matrix.ui.messages.reply.map
import io.element.android.libraries.matrix.ui.model.getAvatarData
import io.element.android.libraries.matrix.ui.room.getDirectRoomMember
import io.element.android.libraries.recentemojis.api.AddRecentEmoji
import io.element.android.libraries.textcomposer.model.MessageComposerMode
import io.element.android.features.messages.impl.R
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.services.analytics.api.AnalyticsService
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

@AssistedInject
class MessagesPresenter(
    @Assisted private val navigator: MessagesNavigator,
    private val room: JoinedRoom,
    @Assisted private val composerPresenter: Presenter<MessageComposerState>,
    voiceMessageComposerPresenterFactory: DefaultVoiceMessageComposerPresenter.Factory,
    @Assisted private val timelinePresenter: Presenter<TimelineState>,
    private val timelineProtectionPresenter: Presenter<TimelineProtectionState>,
    private val identityChangeStatePresenter: Presenter<IdentityChangeState>,
    private val historyVisibleStatePresenter: Presenter<HistoryVisibleState>,
    private val linkPresenter: Presenter<LinkState>,
    @Assisted private val actionListPresenter: Presenter<ActionListState>,
    private val customReactionPresenter: Presenter<CustomReactionState>,
    private val reactionSummaryPresenter: Presenter<ReactionSummaryState>,
    private val readReceiptBottomSheetPresenter: Presenter<ReadReceiptBottomSheetState>,
    private val pinnedMessagesBannerPresenter: Presenter<PinnedMessagesBannerState>,
    private val roomCallStatePresenter: Presenter<RoomCallState>,
    private val roomMemberModerationPresenter: Presenter<RoomMemberModerationState>,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val dispatchers: CoroutineDispatchers,
    private val clipboardHelper: ClipboardHelper,
    private val htmlConverterProvider: HtmlConverterProvider,
    private val buildMeta: BuildMeta,
    @Assisted private val timelineController: TimelineController,
    private val permalinkParser: PermalinkParser,
    private val analyticsService: AnalyticsService,
    private val encryptionService: EncryptionService,
    private val featureFlagService: FeatureFlagService,
    private val addRecentEmoji: AddRecentEmoji,
    private val markAsFullyRead: MarkAsFullyRead,
    private val ollamaApi: io.element.android.libraries.network.ollama.OllamaApi,
    private val walletService: io.element.android.libraries.network.wallet.WalletService,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
    private val dmPeerStatusPresenter: io.element.android.features.messages.impl.topbars.DmPeerStatusPresenter,
) : Presenter<MessagesState> {
    @AssistedFactory
    interface Factory {
        fun create(
            navigator: MessagesNavigator,
            composerPresenter: Presenter<MessageComposerState>,
            timelinePresenter: Presenter<TimelineState>,
            actionListPresenter: Presenter<ActionListState>,
            timelineController: TimelineController,
        ): MessagesPresenter
    }

    private val voiceMessageComposerPresenter = voiceMessageComposerPresenterFactory.create(
        timelineMode = timelineController.mainTimelineMode()
    )

    private val markingAsReadAndExiting = AtomicBoolean(false)

    private companion object {
        // Bodies of the m.room.message we drop into the room at each refund lifecycle step, so
        // the *other* party's existing Matrix push pipeline (homeserver → Sygnal → FCM) delivers
        // a notification — even when their app is backgrounded or killed. Each mirrors a
        // translatable="false" string in do_not_translate.xml; kept as constants here to avoid
        // threading a Context through MessagesPresenter's AssistedFactory just for three strings.
        private const val REFUND_REQUEST_CHAT_NOTIFICATION_BODY = "Refund requested for the held credits"
        private const val REFUND_APPROVED_CHAT_NOTIFICATION_BODY = "Your refund was approved — credits returned to your wallet"
        private const val REFUND_REJECTED_CHAT_NOTIFICATION_BODY = "Your refund was rejected by the consultant"
        // Posted when the server's 24h cron auto-approves an unattended refund. Reads naturally
        // for either reader: the client sees "your refund was auto-approved", the consultant
        // sees "the refund went through automatically because they didn't act in time".
        private const val REFUND_AUTO_APPROVED_CHAT_NOTIFICATION_BODY = "Refund auto-approved after 24h with no response — credits returned to the client"
    }

    // Chat-local toast channel. Refund-flow snackbars (request sent / approved / rejected / failed)
    // are emitted here instead of via the global SnackbarDispatcher to keep them confined to the
    // chat screen — the global queue was leaking messages onto the chat-list scaffold when the
    // user navigated back before the snackbar had finished displaying.
    private val chatTransientEvents = MutableSharedFlow<Int>(extraBufferCapacity = 8)

    @Composable
    override fun present(): MessagesState {
        htmlConverterProvider.Update()

        val coroutineScope = rememberCoroutineScope()
        val roomInfo by room.roomInfoFlow.collectAsState()
        val localCoroutineScope = rememberCoroutineScope()
        val composerState = composerPresenter.present()
        val voiceMessageComposerState = voiceMessageComposerPresenter.present()
        val timelineState = timelinePresenter.present()
        val timelineProtectionState = timelineProtectionPresenter.present()
        val identityChangeState = identityChangeStatePresenter.present()
        val historyVisibleState = historyVisibleStatePresenter.present()
        val actionListState = actionListPresenter.present()
        val linkState = linkPresenter.present()
        val customReactionState = customReactionPresenter.present()
        val reactionSummaryState = reactionSummaryPresenter.present()
        val readReceiptBottomSheetState = readReceiptBottomSheetPresenter.present()
        val pinnedMessagesBannerState = pinnedMessagesBannerPresenter.present()
        val roomCallState = roomCallStatePresenter.present()

        // Media type of the room's ONGOING call (drives the Join buttons' phone-vs-camera icon).
        // Resolved from the wallet call-type record whenever a call becomes ongoing; defaults to
        // voice when unknown, matching the voice-first product.
        var ongoingCallIsVideo by remember { mutableStateOf(false) }
        val hasOngoingCall = roomCallState is io.element.android.features.roomcall.api.RoomCallState.OnGoing
        LaunchedEffect(hasOngoingCall) {
            if (hasOngoingCall) {
                ongoingCallIsVideo = walletService.getRoomCallType(room.roomId.value) == "video"
            }
        }
        val roomMemberModerationState = roomMemberModerationPresenter.present()

        val userEventPermissions by room.permissionsAsState(UserEventPermissions.DEFAULT) { perms ->
            perms.userEventPermissions()
        }

        val roomAvatar by remember {
            derivedStateOf { roomInfo.avatarData() }
        }
        val heroes by remember {
            derivedStateOf {
                roomInfo.heroes.map { it.getAvatarData(AvatarSize.TimelineRoom) }.toImmutableList()
            }
        }

        var hasDismissedInviteDialog by rememberSaveable {
            mutableStateOf(false)
        }
        LaunchedEffect(Unit) {
            // Remove the unread flag on entering but don't send read receipts
            // as those will be handled by the timeline.
            withContext(dispatchers.io) {
                room.setUnreadFlag(isUnread = false)

                // If for some reason the encryption state is unknown, fetch it
                if (roomInfo.isEncrypted == null) {
                    room.getUpdatedIsEncrypted()
                }
            }
        }

        val inviteProgress = remember { mutableStateOf<AsyncData<Unit>>(AsyncData.Uninitialized) }
        var showReinvitePrompt by remember { mutableStateOf(false) }
        val composerHasFocus by remember { derivedStateOf { composerState.textEditorState.hasFocus() } }
        LaunchedEffect(hasDismissedInviteDialog, composerHasFocus, roomInfo) {
            withContext(dispatchers.io) {
                showReinvitePrompt = !hasDismissedInviteDialog && composerHasFocus && roomInfo.isDm && roomInfo.activeMembersCount == 1L
            }
        }

        val snackbarMessage by snackbarDispatcher.collectSnackbarMessageAsState()

        var dmUserVerificationState by remember { mutableStateOf<IdentityState?>(null) }

        val membersState by room.membersStateFlow.collectAsState()
        val dmRoomMember by room.getDirectRoomMember(membersState)
        val roomMemberIdentityStateChanges = identityChangeState.roomMemberIdentityStateChanges

        LifecycleResumeEffect(dmRoomMember, roomInfo.isEncrypted) {
            if (roomInfo.isEncrypted == true) {
                val dmRoomMemberId = dmRoomMember?.userId
                localCoroutineScope.launch {
                    dmRoomMemberId?.let { userId ->
                        dmUserVerificationState = roomMemberIdentityStateChanges.find { it.identityRoomMember.userId == userId }?.identityState
                            ?: encryptionService.getUserIdentity(userId).getOrNull()
                    }
                }
            }
            onPauseOrDispose {}
        }

        val summary = remember { mutableStateOf<AsyncData<String>>(AsyncData.Uninitialized) }

        val refundStatus = remember { mutableStateOf<String?>(null) }
        val pendingHoldId = remember { mutableStateOf<String?>(null) }
        val refundRequestId = remember { mutableStateOf<String?>(null) }
        val isConsultantInThisRoom = remember { mutableStateOf(false) }
        val isRefundButtonVisible = remember { mutableStateOf(false) }
        val refundHeldAmount = remember { mutableStateOf<Double?>(null) }
        val isRefundRequestInProgress = remember { mutableStateOf(false) }
        val notifiedRefundRequestIds = remember { mutableSetOf<String>() }
        val otherUserId = dmRoomMember?.userId?.value
        // Badge (consultant designation) and presence shown under the partner's name in a DM.
        val dmPeerStatus = dmPeerStatusPresenter.present(
            sessionId = room.sessionId.value,
            peerId = otherUserId,
            // A "contact" for last-seen privacy: both people have joined the chat.
            isPeerJoined = dmRoomMember?.membership == RoomMembershipState.JOIN,
        )

        LaunchedEffect(otherUserId) {
            val myUserId = room.sessionId.value
            while (true) {
                otherUserId?.let { partnerId ->
                    try {
                        val status = walletService.getPendingHoldStatus(myUserId, partnerId)
                        Timber.d("[Refund] PendingHoldStatus: isActive=${status.isActive}, isRefundActive=${status.isRefundActive}, refundStatus=${status.refundStatus}, holdId=${status.holdIdString}, refundReqId=${status.refundRequestIdString}, clientId=${status.clientId}, consultantId=${status.consultantId}")
                        // Server bidirectional lookup: compare my id against the hold's consultantId to know my role.
                        val amConsultant = status.consultantId != null && status.consultantId == myUserId
                        isConsultantInThisRoom.value = amConsultant

                        if (status.exists && status.isRefundActive == 1) {
                            refundStatus.value = status.refundStatus
                            pendingHoldId.value = status.holdIdString
                            refundRequestId.value = status.refundRequestIdString
                            refundHeldAmount.value = status.amount
                            isRefundButtonVisible.value = true

                            // The in-chat RefundRequestBanner at the top is the consultant's signal
                            // that a refund needs attention; a separate snackbar here was redundant
                            // and worse, leaked through the global dispatcher onto the chat list.
                            // The chat-list-row "Refund" badge handles the home-screen affordance.
                            // (Field kept for the bidirectional poll's existing dedupe logic if
                            // we ever decide to re-add a contextual notification.)
                            val reqId = status.refundRequestIdString
                            if (amConsultant && status.refundStatus == "requested" && reqId != null) {
                                notifiedRefundRequestIds.add(reqId)
                            }
                        } else {
                            Timber.d("[Refund] No active hold; hiding refund UI")
                            if (isRefundButtonVisible.value) {
                                // A refundable session just ended - its refund completed (fully or
                                // partially) or it settled. Re-check whether a hold still covers the
                                // chat so the client's next message warns that it starts a new paid
                                // session, and refresh the balance the refund credited.
                                walletService.checkHoldExists(myUserId, partnerId)
                                walletService.refreshBalance(myUserId)
                            }
                            isRefundButtonVisible.value = false
                            refundStatus.value = null
                            pendingHoldId.value = null
                            refundRequestId.value = null
                            refundHeldAmount.value = null
                        }

                        // Auto-approval push-notification pickup: when the cron auto-approves an
                        // unattended refund it sets RefundRequest.notification_sent=0 and the
                        // backend surfaces it here. The first app to call
                        // POST /v1/refund/auto-approval-claim/:id wins the right to drop a
                        // Matrix m.room.message into the room — which then push-notifies the
                        // OTHER party via the existing homeserver → Sygnal → FCM pipeline.
                        // The party that "wins" already has the chat open so doesn't need the
                        // push; the other party (likely app-closed) gets it like any other chat
                        // message. Best-effort throughout: claim failure or Matrix send failure
                        // do not roll back the refund itself — credits are already returned.
                        val pendingNotif = status.pendingAutoApprovalNotification
                        if (pendingNotif != null) {
                            val refundIdStr = pendingNotif.refundRequestId.toString()
                            if (!notifiedRefundRequestIds.contains(refundIdStr)) {
                                // Local dedupe first so we don't pound the claim endpoint on every
                                // 15s tick if the server's eventual-consistency window is wide.
                                notifiedRefundRequestIds.add(refundIdStr)
                                runCatchingExceptions {
                                    val claimed = walletService.claimAutoApprovalNotification(
                                        refundRequestId = pendingNotif.refundRequestId,
                                        callerUserId = myUserId,
                                    )
                                    if (claimed) {
                                        // We won the claim — drop the in-room notification message.
                                        // Body matches REFUND_AUTO_APPROVED_CHAT_NOTIFICATION_BODY
                                        // (companion object below) so it reads naturally in chat
                                        // history and on the push lockscreen preview.
                                        room.liveTimeline.sendMessage(
                                            body = REFUND_AUTO_APPROVED_CHAT_NOTIFICATION_BODY,
                                            htmlBody = null,
                                            intentionalMentions = emptyList(),
                                        )
                                        Timber.d("[Refund] Posted auto-approval Matrix message for refund $refundIdStr")
                                    } else {
                                        Timber.d("[Refund] Auto-approval claim lost for refund $refundIdStr (other side announced)")
                                    }
                                }.onFailure { e ->
                                    Timber.w(e, "[Refund] Auto-approval notification flow failed for $refundIdStr")
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Timber.e(e, "[Refund] Failed to get pending hold status for $partnerId")
                    }
                }
                kotlinx.coroutines.delay(15000)
            }
        }

        fun handleSummarize(duration: SummaryDuration) {
            localCoroutineScope.launch {
                summary.value = AsyncData.Loading()
                try {
                    val messages = getChatHistory(duration, timelineState)

                    if (messages.isBlank()) {
                        summary.value = AsyncData.Success("No messages found in the selected period.")
                        return@launch
                    }

                    val prompt = "Summarize the following chat transcript concisely:\n\n$messages"
                    val response = ollamaApi.generate(
                        io.element.android.libraries.network.ollama.OllamaGenerateRequest(
                            model = "gemma4:e2b",
                            prompt = prompt
                        )
                    )
                    summary.value = AsyncData.Success(response.response)
                } catch (e: Exception) {
                    summary.value = AsyncData.Failure(e)
                }
            }
        }

        fun handleAskAI(question: String) {
            if (question == "DUMMY_TRIGGER") {
                summary.value = AsyncData.Success("ASK_AI_TRIGGER")
                return
            }
            localCoroutineScope.launch {
                summary.value = AsyncData.Loading()
                try {
                    val history = getChatHistory(SummaryDuration.LastMonth, timelineState)
                    val prompt = "Context from chat history:\n$history\n\nQuestion: $question\n\nAnswer the question based on the context provided."
                    val response = ollamaApi.generate(
                        io.element.android.libraries.network.ollama.OllamaGenerateRequest(
                            model = "gemma4:e2b",
                            prompt = prompt
                        )
                    )
                    summary.value = AsyncData.Success(response.response)
                } catch (e: Exception) {
                    summary.value = AsyncData.Failure(e)
                }
            }
        }

        fun handleEvent(event: MessagesEvents) {
            when (event) {
                is MessagesEvents.HandleAction -> {
                    localCoroutineScope.handleTimelineAction(
                        action = event.action,
                        targetEvent = event.event,
                        composerState = composerState,
                        enableTextFormatting = composerState.showTextFormatting,
                        timelineState = timelineState,
                        timelineProtectionState = timelineProtectionState,
                    )
                }
                is MessagesEvents.ToggleReaction -> {
                    localCoroutineScope.toggleReaction(event.emoji, event.eventOrTransactionId)
                }
                is MessagesEvents.InviteDialogDismissed -> {
                    hasDismissedInviteDialog = true

                    if (event.action == InviteDialogAction.Invite) {
                        localCoroutineScope.reinviteOtherUser(inviteProgress)
                    }
                }
                is MessagesEvents.Dismiss -> actionListState.eventSink(ActionListEvents.Clear)
                is MessagesEvents.OnUserClicked -> {
                    roomMemberModerationState.eventSink(RoomMemberModerationEvents.ShowActionsForUser(event.user))
                }
                is MessagesEvents.MarkAsFullyReadAndExit -> coroutineScope.launch {
                    if (!markingAsReadAndExiting.getAndSet(true)) {
                        val latestEventId = room.liveTimeline.getLatestEventId().getOrElse {
                            Timber.w(it, "Failed to get latest event id to mark as fully read")
                            navigator.close()
                            return@launch
                        }
                        latestEventId?.let { eventId ->
                            sessionCoroutineScope.launch {
                                markAsFullyRead(room.roomId, eventId)
                            }
                        }
                        navigator.close()
                        markingAsReadAndExiting.set(false)
                    }
                }
                is MessagesEvents.Summarize -> handleSummarize(event.duration)
                is MessagesEvents.AskAI -> handleAskAI(event.question)
                is MessagesEvents.DismissSummary -> summary.value = AsyncData.Uninitialized
                is MessagesEvents.RequestRefund -> {
                    if (isRefundRequestInProgress.value) return
                    val holdId = pendingHoldId.value
                    val partnerId = otherUserId
                    if (holdId == null || partnerId == null) {
                        Timber.w("[Refund] Cannot request refund: holdId=$holdId, partnerId=$partnerId")
                        return
                    }
                    localCoroutineScope.launch {
                        isRefundRequestInProgress.value = true
                        val result = walletService.requestRefund(room.sessionId.value, partnerId, holdId)
                        result.onSuccess {
                            refundStatus.value = "requested"
                            chatTransientEvents.tryEmit(R.string.screen_messages_refund_request_sent_announcement)
                            // Post a normal m.room.message into the room so the consultant gets a
                            // push notification through the existing Matrix homeserver → Sygnal → FCM
                            // pipeline — the same path used for regular chat messages, so it works
                            // when the app is backgrounded or killed. The body is intentionally short
                            // and prefixed with a bell so it's easy to recognise in the notification
                            // tray and in chat history (which doubles as a refund audit trail).
                            // Best-effort: if the Matrix send fails we don't roll the refund back —
                            // the consultant will still see the in-app banner / chat-list badge the
                            // next time they open the app, and the snackbar above already confirmed
                            // the refund request itself succeeded on the wallet backend.
                            runCatchingExceptions {
                                // Hardcoded to mirror the value of
                                // R.string.screen_messages_refund_request_chat_notification
                                // (which is translatable="false"). Avoids threading a Context
                                // through MessagesPresenter's AssistedFactory just for one string.
                                room.liveTimeline.sendMessage(
                                    body = REFUND_REQUEST_CHAT_NOTIFICATION_BODY,
                                    htmlBody = null,
                                    intentionalMentions = emptyList(),
                                )
                            }.onFailure { e ->
                                Timber.w(e, "[Refund] Failed to post Matrix notification message; consultant push skipped")
                            }
                        }.onFailure {
                            chatTransientEvents.tryEmit(CommonStrings.common_error)
                        }
                        isRefundRequestInProgress.value = false
                    }
                }
                is MessagesEvents.ApproveRefund -> {
                    if (isRefundRequestInProgress.value) return
                    val reqId = refundRequestId.value
                    val holdId = pendingHoldId.value
                    if (reqId == null || holdId == null) {
                        Timber.w("[Refund] Cannot approve: reqId=$reqId, holdId=$holdId")
                        return
                    }
                    // null => full refund; a positive value is a partial refund (consultant keeps the rest).
                    val refundAmount = event.refundAmount
                    localCoroutineScope.launch {
                        isRefundRequestInProgress.value = true
                        val result = walletService.approveRefund(reqId, holdId, refundAmount)
                        result.onSuccess { response ->
                            refundStatus.value = "approved"
                            isRefundButtonVisible.value = false
                            chatTransientEvents.tryEmit(R.string.screen_messages_refund_approved_announcement)
                            // Refresh the chat-list pending-refund badge set: this client's
                            // request is now resolved and should disappear from the list.
                            walletService.refreshPendingRefundRequests(room.sessionId.value)
                            // Mirror of the RequestRefund path: drop a Matrix message into the
                            // room so the *client's* homeserver → Sygnal → FCM pipeline pushes
                            // the approval outcome to their device even when the app is closed.
                            // Best-effort: failure here doesn't roll back the refund — the
                            // returned credits are already in the client's wallet, and the
                            // existing 15s status poll / chat-list refresh will surface the
                            // change next time the client opens the app.
                            //
                            // For a PARTIAL refund, state the actual amount returned so the client
                            // isn't misled into thinking the whole hold came back. Full refunds keep
                            // the generic wording.
                            val returnedAmount = response.amount ?: refundAmount
                            val approvalBody = if (refundAmount != null && returnedAmount != null) {
                                val amtStr = if (returnedAmount % 1.0 == 0.0) {
                                    returnedAmount.toLong().toString()
                                } else {
                                    returnedAmount.toString()
                                }
                                "Your refund was approved — $amtStr credits returned to your wallet"
                            } else {
                                REFUND_APPROVED_CHAT_NOTIFICATION_BODY
                            }
                            runCatchingExceptions {
                                room.liveTimeline.sendMessage(
                                    body = approvalBody,
                                    htmlBody = null,
                                    intentionalMentions = emptyList(),
                                )
                            }.onFailure { e ->
                                Timber.w(e, "[Refund] Failed to post Matrix notification on approve; client push skipped")
                            }
                        }.onFailure {
                            chatTransientEvents.tryEmit(CommonStrings.common_error)
                        }
                        isRefundRequestInProgress.value = false
                    }
                }
                is MessagesEvents.RejectRefund -> {
                    if (isRefundRequestInProgress.value) return
                    val reqId = refundRequestId.value
                    if (reqId == null) {
                        Timber.w("[Refund] Cannot reject: reqId is null")
                        return
                    }
                    localCoroutineScope.launch {
                        isRefundRequestInProgress.value = true
                        val result = walletService.rejectRefund(reqId)
                        result.onSuccess {
                            refundStatus.value = "rejected"
                            chatTransientEvents.tryEmit(R.string.screen_messages_refund_rejected_announcement)
                            // Refresh the chat-list pending-refund badge set: this request is
                            // now in 'rejected' state and should disappear from the list.
                            walletService.refreshPendingRefundRequests(room.sessionId.value)
                            // Same trick as the approve path — notify the client that their
                            // refund was declined. Best-effort, no rollback on send failure;
                            // the backend has already moved the request to 'rejected' and the
                            // client's 15s poll will pick it up regardless.
                            runCatchingExceptions {
                                room.liveTimeline.sendMessage(
                                    body = REFUND_REJECTED_CHAT_NOTIFICATION_BODY,
                                    htmlBody = null,
                                    intentionalMentions = emptyList(),
                                )
                            }.onFailure { e ->
                                Timber.w(e, "[Refund] Failed to post Matrix notification on reject; client push skipped")
                            }
                        }.onFailure {
                            chatTransientEvents.tryEmit(CommonStrings.common_error)
                        }
                        isRefundRequestInProgress.value = false
                    }
                }
            }
        }

        return MessagesState(
            roomId = room.roomId,
            roomName = roomInfo.name,
            roomAvatar = roomAvatar,
            heroes = heroes,
            userEventPermissions = userEventPermissions,
            composerState = composerState,
            voiceMessageComposerState = voiceMessageComposerState,
            timelineState = timelineState,
            timelineProtectionState = timelineProtectionState,
            identityChangeState = identityChangeState,
            historyVisibleState = historyVisibleState,
            linkState = linkState,
            actionListState = actionListState,
            customReactionState = customReactionState,
            reactionSummaryState = reactionSummaryState,
            readReceiptBottomSheetState = readReceiptBottomSheetState,
            snackbarMessage = snackbarMessage,
            inviteProgress = inviteProgress.value,
            showReinvitePrompt = showReinvitePrompt,
            enableTextFormatting = MessageComposerConfig.ENABLE_RICH_TEXT_EDITING,
            roomCallState = roomCallState,
            appName = buildMeta.applicationName,
            pinnedMessagesBannerState = pinnedMessagesBannerState,
            dmUserVerificationState = dmUserVerificationState,
            roomMemberModerationState = roomMemberModerationState,
            successorRoom = roomInfo.successorRoom,
            summary = summary.value,
            refundStatus = refundStatus.value,
            pendingHoldId = pendingHoldId.value,
            isRefundRequestInProgress = isRefundRequestInProgress.value,
            isRefundButtonVisible = isRefundButtonVisible.value,
            isConsultantInThisRoom = isConsultantInThisRoom.value,
            refundRequestId = refundRequestId.value,
            refundHeldAmount = refundHeldAmount.value,
            ongoingCallIsVideo = ongoingCallIsVideo,
            dmPeerStatus = dmPeerStatus,
            chatTransientEvents = chatTransientEvents,
            eventSink = ::handleEvent,
        )
    }

    private fun RoomInfo.avatarData(): AvatarData {
        return AvatarData(
            id = id.value,
            name = name,
            url = avatarUrl,
            size = AvatarSize.TimelineRoom
        )
    }

    private fun getChatHistory(duration: SummaryDuration, timelineState: TimelineState): String {
        return timelineState.timelineItems
            .filterIsInstance<TimelineItem.Event>()
            .filter { it.content is TimelineItemTextBasedContent }
            .let { items ->
                val now = System.currentTimeMillis()
                val threshold = when (duration) {
                    SummaryDuration.LastDay -> 24 * 60 * 60 * 1000L
                    SummaryDuration.LastWeek -> 7 * 24 * 60 * 60 * 1000L
                    SummaryDuration.LastMonth -> 30 * 24 * 60 * 60 * 1000L
                }
                items.filter { now - it.sentTimeMillis < threshold }
            }
            .take(100)
            .reversed()
            .joinToString("\n") { "${it.safeSenderName}: ${(it.content as TimelineItemTextBasedContent).plainText}" }
    }

    private fun CoroutineScope.handleTimelineAction(
        action: TimelineItemAction,
        targetEvent: TimelineItem.Event,
        composerState: MessageComposerState,
        timelineProtectionState: TimelineProtectionState,
        enableTextFormatting: Boolean,
        timelineState: TimelineState,
    ) = launch {
        when (action) {
            TimelineItemAction.CopyText -> handleCopyContents(targetEvent)
            TimelineItemAction.CopyCaption -> handleCopyCaption(targetEvent)
            TimelineItemAction.CopyLink -> handleCopyLink(targetEvent)
            TimelineItemAction.Redact -> handleActionRedact(targetEvent)
            TimelineItemAction.Edit,
            TimelineItemAction.EditPoll -> handleActionEdit(targetEvent, composerState, enableTextFormatting)
            TimelineItemAction.AddCaption -> handleActionAddCaption(targetEvent, composerState)
            TimelineItemAction.EditCaption -> handleActionEditCaption(targetEvent, composerState)
            TimelineItemAction.RemoveCaption -> handleRemoveCaption(targetEvent)
            TimelineItemAction.Reply -> handleActionReply(targetEvent, composerState, timelineProtectionState)
            TimelineItemAction.ReplyInThread -> {
                val displayThreads = featureFlagService.isFeatureEnabled(FeatureFlags.Threads)
                if (displayThreads) {
                    // Get either the thread id this event is in, or the event id if it's not in a thread so we can start one
                    val threadId = when (targetEvent.threadInfo) {
                        is TimelineItemThreadInfo.ThreadResponse -> targetEvent.threadInfo.threadRootId
                        is TimelineItemThreadInfo.ThreadRoot, null -> targetEvent.eventId?.toThreadId()
                    } ?: return@launch
                    navigator.navigateToThread(threadId, null)
                } else {
                    handleActionReply(targetEvent, composerState, timelineProtectionState)
                }
            }
            TimelineItemAction.ViewSource -> handleShowDebugInfoAction(targetEvent)
            TimelineItemAction.Forward -> handleForwardAction(targetEvent)
            TimelineItemAction.ReportContent -> handleReportAction(targetEvent)
            TimelineItemAction.EndPoll -> handleEndPollAction(targetEvent, timelineState)
            TimelineItemAction.Pin -> handlePinAction(targetEvent)
            TimelineItemAction.Unpin -> handleUnpinAction(targetEvent)
            TimelineItemAction.ViewInTimeline -> Unit
        }
    }

    private suspend fun handleRemoveCaption(targetEvent: TimelineItem.Event) {
        timelineController.invokeOnCurrentTimeline {
            editCaption(
                eventOrTransactionId = targetEvent.eventOrTransactionId,
                caption = null,
                formattedCaption = null,
            )
        }
    }

    private suspend fun handlePinAction(targetEvent: TimelineItem.Event) {
        if (targetEvent.eventId == null) return
        analyticsService.capture(
            PinUnpinAction(
                from = PinUnpinAction.From.Timeline,
                kind = PinUnpinAction.Kind.Pin,
            )
        )
        timelineController.invokeOnCurrentTimeline {
            pinEvent(targetEvent.eventId)
                .onFailure {
                    Timber.e(it, "Failed to pin event ${targetEvent.eventId}")
                    snackbarDispatcher.post(SnackbarMessage(CommonStrings.common_error))
                }
        }
    }

    private suspend fun handleUnpinAction(targetEvent: TimelineItem.Event) {
        if (targetEvent.eventId == null) return
        analyticsService.capture(
            PinUnpinAction(
                from = PinUnpinAction.From.Timeline,
                kind = PinUnpinAction.Kind.Unpin,
            )
        )
        timelineController.invokeOnCurrentTimeline {
            unpinEvent(targetEvent.eventId)
                .onFailure {
                    Timber.e(it, "Failed to unpin event ${targetEvent.eventId}")
                    snackbarDispatcher.post(SnackbarMessage(CommonStrings.common_error))
                }
        }
    }

    private fun CoroutineScope.toggleReaction(
        emoji: String,
        eventOrTransactionId: EventOrTransactionId,
    ) = launch(dispatchers.io) {
        timelineController.invokeOnCurrentTimeline {
            toggleReaction(emoji, eventOrTransactionId)
                .flatMap { added -> if (added) addRecentEmoji(emoji) else Result.success(Unit) }
                .onFailure { Timber.e(it) }
        }
    }

    private fun CoroutineScope.reinviteOtherUser(inviteProgress: MutableState<AsyncData<Unit>>) = launch(dispatchers.io) {
        inviteProgress.value = AsyncData.Loading()
        runCatchingExceptions {
            val memberList = when (val memberState = room.membersStateFlow.value) {
                is RoomMembersState.Ready -> memberState.roomMembers
                is RoomMembersState.Error -> memberState.prevRoomMembers.orEmpty()
                else -> emptyList()
            }

            val member = memberList.first { it.userId != room.sessionId }
            room.inviteUserById(member.userId).onFailure { t ->
                Timber.e(t, "Failed to reinvite DM partner")
            }.getOrThrow()
        }.fold(
            onSuccess = {
                inviteProgress.value = AsyncData.Success(Unit)
            },
            onFailure = {
                inviteProgress.value = AsyncData.Failure(it)
            }
        )
    }

    private suspend fun handleActionRedact(event: TimelineItem.Event) {
        timelineController.invokeOnCurrentTimeline {
            redactEvent(eventOrTransactionId = event.eventOrTransactionId, reason = null)
                .onFailure { Timber.e(it) }
        }
    }

    private fun handleActionEdit(
        targetEvent: TimelineItem.Event,
        composerState: MessageComposerState,
        enableTextFormatting: Boolean,
    ) {
        when (targetEvent.content) {
            is TimelineItemPollContent -> {
                if (targetEvent.eventId == null) return
                navigator.navigateToEditPoll(targetEvent.eventId)
            }
            else -> {
                val composerMode = MessageComposerMode.Edit(
                    targetEvent.eventOrTransactionId,
                    (targetEvent.content as? TimelineItemTextBasedContent)?.let {
                        if (enableTextFormatting) {
                            it.htmlBody ?: it.body
                        } else {
                            it.body
                        }
                    }.orEmpty(),
                )
                composerState.eventSink(
                    MessageComposerEvent.SetMode(composerMode)
                )
            }
        }
    }

    private fun handleActionAddCaption(
        targetEvent: TimelineItem.Event,
        composerState: MessageComposerState,
    ) {
        val composerMode = MessageComposerMode.EditCaption(
            eventOrTransactionId = targetEvent.eventOrTransactionId,
            content = "",
        )
        composerState.eventSink(
            MessageComposerEvent.SetMode(composerMode)
        )
    }

    private fun handleActionEditCaption(
        targetEvent: TimelineItem.Event,
        composerState: MessageComposerState,
    ) {
        val composerMode = MessageComposerMode.EditCaption(
            eventOrTransactionId = targetEvent.eventOrTransactionId,
            content = (targetEvent.content as? TimelineItemEventContentWithAttachment)?.caption.orEmpty(),
        )
        composerState.eventSink(
            MessageComposerEvent.SetMode(composerMode)
        )
    }

    private suspend fun handleActionReply(
        targetEvent: TimelineItem.Event,
        composerState: MessageComposerState,
        timelineProtectionState: TimelineProtectionState,
    ) {
        if (targetEvent.eventId == null) return
        timelineController.invokeOnCurrentTimeline {
            val replyToDetails = loadReplyDetails(targetEvent.eventId).map(permalinkParser)
            val composerMode = MessageComposerMode.Reply(
                replyToDetails = replyToDetails,
                hideImage = timelineProtectionState.hideMediaContent(targetEvent.eventId),
            )
            composerState.eventSink(
                MessageComposerEvent.SetMode(composerMode)
            )
        }
    }

    private fun handleShowDebugInfoAction(event: TimelineItem.Event) {
        navigator.navigateToEventDebugInfo(event.eventId, event.debugInfo)
    }

    private fun handleForwardAction(event: TimelineItem.Event) {
        if (event.eventId == null) return
        navigator.forwardEvent(event.eventId)
    }

    private fun handleReportAction(event: TimelineItem.Event) {
        if (event.eventId == null) return
        navigator.navigateToReportMessage(event.eventId, event.senderId)
    }

    private fun handleEndPollAction(
        event: TimelineItem.Event,
        timelineState: TimelineState,
    ) {
        event.eventId?.let { timelineState.eventSink(TimelineEvents.EndPoll(it)) }
    }

    private suspend fun handleCopyLink(event: TimelineItem.Event) {
        event.eventId ?: return
        room.getPermalinkFor(event.eventId).fold(
            onSuccess = { permalink ->
                clipboardHelper.copyPlainText(permalink)
                snackbarDispatcher.post(SnackbarMessage(CommonStrings.common_link_copied_to_clipboard))
            },
            onFailure = {
                Timber.e(it, "Failed to get permalink for event ${event.eventId}")
                snackbarDispatcher.post(SnackbarMessage(CommonStrings.common_error))
            }
        )
    }

    private fun handleCopyContents(event: TimelineItem.Event) {
        val content = when (event.content) {
            is TimelineItemTextBasedContent -> event.content.body
            is TimelineItemStateContent -> event.content.body
            else -> return
        }
        clipboardHelper.copyPlainText(content)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            snackbarDispatcher.post(SnackbarMessage(R.string.screen_room_timeline_message_copied))
        }
    }

    private fun handleCopyCaption(event: TimelineItem.Event) {
        val content = (event.content as? TimelineItemEventContentWithAttachment)?.caption ?: return
        clipboardHelper.copyPlainText(content)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            snackbarDispatcher.post(SnackbarMessage(CommonStrings.common_copied_to_clipboard))
        }
    }
}
