package app.ottermsg

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.compose.ui.platform.LocalContext
import app.ottermsg.calls.CallActivity
import app.ottermsg.core.data.account.LocalAccount
import app.ottermsg.feature.chats.ChatListRoute
import app.ottermsg.feature.chats.InviteRoute
import app.ottermsg.feature.chats.NewChatRoute
import app.ottermsg.feature.conversation.ConversationRoute
import app.ottermsg.feature.conversation.ConversationViewModel
import app.ottermsg.feature.conversation.MessageInfoRoute
import app.ottermsg.feature.conversation.MessageInfoViewModel
import app.ottermsg.feature.conversation.PinnedListRoute
import app.ottermsg.feature.conversation.PinnedListViewModel
import app.ottermsg.feature.groups.AddMembersRoute
import app.ottermsg.feature.groups.GroupInfoRoute
import app.ottermsg.feature.groups.GroupInfoViewModel
import app.ottermsg.feature.groups.NewGroupRoute
import app.ottermsg.feature.onboarding.OnboardingRoute
import app.ottermsg.feature.location.LiveMapRoute
import app.ottermsg.feature.location.LocationPickerRoute
import app.ottermsg.feature.location.LocationViewModel
import app.ottermsg.feature.media.AvatarViewerRoute
import app.ottermsg.feature.media.ContactProfileRoute
import app.ottermsg.feature.media.ContactProfileViewModel
import app.ottermsg.feature.media.MediaRoutes
import app.ottermsg.feature.media.MediaTab
import app.ottermsg.feature.media.SharedMediaRoute
import app.ottermsg.feature.conversation.PhotoViewerRoute
import app.ottermsg.feature.conversation.PhotoViewerViewModel
import app.ottermsg.feature.settings.AppLockRoute
import app.ottermsg.feature.settings.AppearanceRoute
import app.ottermsg.feature.settings.RecoveryPhraseRoute
import app.ottermsg.feature.settings.EditNameRoute
import app.ottermsg.feature.settings.BackupRoute
import app.ottermsg.feature.settings.backup.ReprotectPromptOnce
import app.ottermsg.feature.settings.NetLogRoute
import app.ottermsg.feature.settings.NetworkStatusRoute
import app.ottermsg.feature.settings.NotificationsRoute
import app.ottermsg.feature.settings.PhotoStorageRoute
import app.ottermsg.feature.settings.ProfileRoute
import app.ottermsg.feature.settings.SettingsRoute
import app.ottermsg.notify.NotificationPermissionOnce
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object Routes {
    const val ONBOARDING = "onboarding"
    const val CHATS = "chats"
    const val NEW_CHAT = "newChat"
    /** `focus` (D149, «Показать в чате»): the local id the chat opens scrolled to; −1 = none. */
    const val CONVERSATION = "conversation/{${ConversationViewModel.ARG_ID}}?${ConversationViewModel.ARG_FOCUS}={${ConversationViewModel.ARG_FOCUS}}"
    const val INVITE = "invite"
    const val SETTINGS = "settings"
    const val PROFILE = "settings/profile"
    const val EDIT_NAME = "settings/profile/name"
    const val PHOTOS = "settings/photos"
    const val BACKUP = "settings/backup"
    const val NOTIFICATIONS = "settings/notifications"
    const val NETLOG = "settings/netlog"
    const val APP_LOCK = "settings/lock"
    const val NETWORK = "settings/network"
    const val APPEARANCE = "settings/appearance"
    const val PHRASE = "settings/phrase"
    /** `chat` (D149): set when opened from «Вложения», for «Показать в чате»; −1 = from the chat. */
    const val PHOTO = "photo/{${PhotoViewerViewModel.ARG_LOCAL_ID}}?${PhotoViewerViewModel.ARG_CHAT}={${PhotoViewerViewModel.ARG_CHAT}}"
    fun photo(localId: Long) = "photo/$localId"
    fun photo(localId: Long, chat: Long) = "photo/$localId?${PhotoViewerViewModel.ARG_CHAT}=$chat"
    const val NEW_GROUP = "newGroup"
    const val GROUP_INFO = "groupInfo/{${GroupInfoViewModel.ARG_GROUP}}"
    const val ADD_MEMBERS = "addMembers/{${GroupInfoViewModel.ARG_GROUP}}"
    fun conversation(id: Long) = "conversation/$id"
    fun conversation(id: Long, focus: Long) = "conversation/$id?${ConversationViewModel.ARG_FOCUS}=$focus"
    /** D161: «Закреплённые сообщения» of a chat. */
    const val PINS = "pins/{${PinnedListViewModel.ARG_CID}}"
    fun pins(cid: Long) = "pins/$cid"
    fun groupInfo(groupIdHex: String) = "groupInfo/$groupIdHex"
    const val MESSAGE_INFO = "messageInfo/{${MessageInfoViewModel.ARG_LOCAL_ID}}"
    fun messageInfo(localId: Long) = "messageInfo/$localId"
    fun addMembers(groupIdHex: String) = "addMembers/$groupIdHex"
    const val LOCATION_PICK = "location/pick/{${LocationViewModel.ARG_CID}}"
    const val LOCATION_MAP = "location/map/{${LocationViewModel.ARG_CID}}?${LocationViewModel.ARG_FOCUS}={${LocationViewModel.ARG_FOCUS}}"
    fun locationPick(cid: Long) = "location/pick/$cid"
    /** [focus] = hex message id of the tapped bubble (the map starts on it). */
    fun locationMap(cid: Long, focus: String? = null) = "location/map/$cid" + (focus?.let { "?${LocationViewModel.ARG_FOCUS}=$it" } ?: "")
    /** D149: the contact profile of a 1:1 chat and the shared media tabs (`tab` = [app.ottermsg.feature.media.MediaTab.arg]). */
    const val PROFILE_CHAT = MediaRoutes.PROFILE
    const val MEDIA = MediaRoutes.MEDIA
    fun profile(cid: Long) = MediaRoutes.profile(cid)
}

@Composable
fun AppNavHost(hasAccount: Boolean, account: StateFlow<LocalAccount?>,
               openConversation: MutableStateFlow<Long?> = MutableStateFlow(null)) {
    val nav = rememberNavController()
    val me by account.collectAsStateWithLifecycle()
    // Notification tap (D62): open that chat on top of the chat list.
    val open by openConversation.collectAsStateWithLifecycle()
    LaunchedEffect(open) {
        val id = open ?: return@LaunchedEffect
        if (hasAccount) nav.navigate(Routes.conversation(id)) { popUpTo(Routes.CHATS) }
        openConversation.value = null
    }
    NavHost(nav, startDestination = if (hasAccount) Routes.CHATS else Routes.ONBOARDING) {
        composable(Routes.ONBOARDING) {
            OnboardingRoute(onDone = { nav.navigate(Routes.CHATS) { popUpTo(Routes.ONBOARDING) { inclusive = true } } })
        }
        composable(Routes.CHATS) {
            // D168: «Обновите защиту копии» once, at an app start with the network reachable — after the notification
            // prompts of this start, so the two dialogs never stack
            var promptsDone by rememberSaveable { mutableStateOf(false) }
            NotificationPermissionOnce(onFinished = { promptsDone = true })
            ReprotectPromptOnce(ready = promptsDone)
            ChatListRoute(
                myName = me?.displayName.orEmpty(), mySeed = me?.userId ?: ByteArray(0),
                onOpen = { nav.navigate(Routes.conversation(it)) },
                onNewChat = { nav.navigate(Routes.NEW_CHAT) },
                onSettings = { nav.navigate(Routes.SETTINGS) },
            )
        }
        composable(Routes.NEW_CHAT) {
            NewChatRoute(
                onBack = { nav.popBackStack() },
                onOpen = { id -> nav.navigate(Routes.conversation(id)) { popUpTo(Routes.CHATS) } },
                onInvite = { nav.navigate(Routes.INVITE) },
                onNewGroup = { nav.navigate(Routes.NEW_GROUP) },
            )
        }
        composable(Routes.NEW_GROUP) {
            NewGroupRoute(onBack = { nav.popBackStack() },
                onCreated = { id -> nav.navigate(Routes.conversation(id)) { popUpTo(Routes.CHATS) } })
        }
        composable(Routes.GROUP_INFO, arguments = listOf(navArgument(GroupInfoViewModel.ARG_GROUP) { type = NavType.StringType })) {
            GroupInfoRoute(onBack = { nav.popBackStack() }, onAddMembers = { nav.navigate(Routes.addMembers(it)) },
                onOpenMedia = { cid -> nav.navigate(MediaRoutes.media(cid, MediaTab.PHOTOS)) })
        }
        composable(Routes.ADD_MEMBERS, arguments = listOf(navArgument(GroupInfoViewModel.ARG_GROUP) { type = NavType.StringType })) {
            AddMembersRoute(onBack = { nav.popBackStack() })
        }
        composable(Routes.CONVERSATION, arguments = listOf(navArgument(ConversationViewModel.ARG_ID) { type = NavType.LongType },
            navArgument(ConversationViewModel.ARG_FOCUS) { type = NavType.LongType; defaultValue = -1L })) { entry ->
            val context = LocalContext.current
            val cid = entry.arguments?.getLong(ConversationViewModel.ARG_ID) ?: 0L
            ConversationRoute(onBack = { nav.popBackStack() }, onOpenGroupInfo = { nav.navigate(Routes.groupInfo(it)) },
                onOpenProfile = { nav.navigate(Routes.profile(cid)) },
                onPickLocation = { nav.navigate(Routes.locationPick(cid)) },
                onOpenLocation = { focus -> nav.navigate(Routes.locationMap(cid, focus)) },
                onOpenPins = { nav.navigate(Routes.pins(cid)) },
                onMessageInfo = { nav.navigate(Routes.messageInfo(it)) }, onOpenPhoto = { nav.navigate(Routes.photo(it)) },
                onCallStarted = { context.startActivity(CallActivity.outgoing(context)) },
                onOpenConversation = { id -> nav.navigate(Routes.conversation(id)) { popUpTo(Routes.CHATS) } })
        }
        composable(Routes.PROFILE_CHAT, arguments = listOf(navArgument(ContactProfileViewModel.ARG_CID) { type = NavType.LongType })) { entry ->
            val context = LocalContext.current
            val cid = entry.arguments?.getLong(ContactProfileViewModel.ARG_CID) ?: 0L
            ContactProfileRoute(onBack = { nav.popBackStack() }, onOpenMedia = { nav.navigate(MediaRoutes.media(cid, it)) },
                onCallStarted = { context.startActivity(CallActivity.outgoing(context)) },
                onOpenAvatar = { nav.navigate(MediaRoutes.avatar(it)) })
        }
        // D162: a profile photo full screen (from the contact profile, or mine from Профиль)
        composable(MediaRoutes.AVATAR, arguments = listOf(navArgument(MediaRoutes.ARG_USER) { type = NavType.StringType })) {
            AvatarViewerRoute(onBack = { nav.popBackStack() })
        }
        composable(Routes.MEDIA, arguments = listOf(navArgument(ContactProfileViewModel.ARG_CID) { type = NavType.LongType },
            navArgument(MediaRoutes.ARG_TAB) { type = NavType.StringType; nullable = true; defaultValue = null })) { entry ->
            val cid = entry.arguments?.getLong(ContactProfileViewModel.ARG_CID) ?: 0L
            SharedMediaRoute(onBack = { nav.popBackStack() }, onOpenPhoto = { nav.navigate(Routes.photo(it, cid)) },
                onOpenPlace = { focus -> nav.navigate(Routes.locationMap(cid, focus)) },
                onOpenConversation = { id -> nav.navigate(Routes.conversation(id)) { popUpTo(Routes.CHATS) } })
        }
        composable(Routes.PINS, arguments = listOf(navArgument(PinnedListViewModel.ARG_CID) { type = NavType.LongType })) { entry ->
            val cid = entry.arguments?.getLong(PinnedListViewModel.ARG_CID) ?: 0L
            // a tap on a pin: back to the chat, opened at that message (M13 focus)
            PinnedListRoute(onBack = { nav.popBackStack() },
                onOpenMessage = { id -> nav.navigate(Routes.conversation(cid, id)) { popUpTo(Routes.CHATS) } })
        }
        composable(Routes.MESSAGE_INFO, arguments = listOf(navArgument(MessageInfoViewModel.ARG_LOCAL_ID) { type = NavType.LongType })) {
            MessageInfoRoute(onBack = { nav.popBackStack() })
        }
        composable(Routes.INVITE) { InviteRoute(onBack = { nav.popBackStack() }) }
        composable(Routes.SETTINGS) {
            SettingsRoute(onBack = { nav.popBackStack() }, onInvite = { nav.navigate(Routes.INVITE) },
                onProfile = { nav.navigate(Routes.PROFILE) }, onPhotos = { nav.navigate(Routes.PHOTOS) },
                onBackup = { nav.navigate(Routes.BACKUP) }, onNotifications = { nav.navigate(Routes.NOTIFICATIONS) },
                onNetwork = { nav.navigate(Routes.NETWORK) }, onAppLock = { nav.navigate(Routes.APP_LOCK) },
                onAppearance = { nav.navigate(Routes.APPEARANCE) }, onPhrase = { nav.navigate(Routes.PHRASE) },
                versionText = AppVersion.current)
        }
        composable(Routes.PROFILE) {
            ProfileRoute(onBack = { nav.popBackStack() }, onEditName = { nav.navigate(Routes.EDIT_NAME) },
                onOpenPhoto = { me?.userId?.let { nav.navigate(MediaRoutes.avatar(it)) } })
        }
        composable(Routes.EDIT_NAME) { EditNameRoute(onBack = { nav.popBackStack() }) }
        composable(Routes.PHOTOS) { PhotoStorageRoute(onBack = { nav.popBackStack() }) }
        composable(Routes.BACKUP) { BackupRoute(onBack = { nav.popBackStack() }) }
        composable(Routes.NOTIFICATIONS) { NotificationsRoute(onBack = { nav.popBackStack() }) }
        composable(Routes.APP_LOCK) { AppLockRoute(onBack = { nav.popBackStack() }) }
        composable(Routes.APPEARANCE) { AppearanceRoute(onBack = { nav.popBackStack() }) }
        composable(Routes.PHRASE) { RecoveryPhraseRoute(onBack = { nav.popBackStack() }, onOpenLock = { nav.navigate(Routes.APP_LOCK) }) }
        composable(Routes.NETWORK) { NetworkStatusRoute(onBack = { nav.popBackStack() }, onNetLog = { nav.navigate(Routes.NETLOG) }) }
        composable(Routes.NETLOG) { NetLogRoute(onBack = { nav.popBackStack() }, versionText = AppVersion.current) }
        composable(Routes.LOCATION_PICK, arguments = listOf(navArgument(LocationViewModel.ARG_CID) { type = NavType.LongType })) {
            LocationPickerRoute(onBack = { nav.popBackStack() })
        }
        composable(Routes.LOCATION_MAP, arguments = listOf(navArgument(LocationViewModel.ARG_CID) { type = NavType.LongType },
            navArgument(LocationViewModel.ARG_FOCUS) { type = NavType.StringType; nullable = true; defaultValue = null })) {
            LiveMapRoute(onBack = { nav.popBackStack() })
        }
        composable(Routes.PHOTO, arguments = listOf(navArgument(PhotoViewerViewModel.ARG_LOCAL_ID) { type = NavType.LongType },
            navArgument(PhotoViewerViewModel.ARG_CHAT) { type = NavType.LongType; defaultValue = -1L })) {
            PhotoViewerRoute(onBack = { nav.popBackStack() },
                onShowInChat = { cid, localId -> nav.navigate(Routes.conversation(cid, localId)) { popUpTo(Routes.CHATS) } })
        }
    }
}
