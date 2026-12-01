package app.ottermsg.core.data.di

import app.ottermsg.core.data.Clock
import app.ottermsg.core.data.security.AppLockStore
import app.ottermsg.core.data.security.Argon2PinHasher
import app.ottermsg.core.data.security.PinHasher
import app.ottermsg.core.data.security.SettingsAppLockStore
import app.ottermsg.core.data.account.SeedVault
import app.ottermsg.core.data.invite.OnlineApi
import app.ottermsg.core.data.group.GroupRepository
import app.ottermsg.core.data.group.GroupStore
import app.ottermsg.core.data.media.AndroidNetworkInfo
import app.ottermsg.core.data.media.MediaRepository
import app.ottermsg.core.data.media.NetworkInfo
import app.ottermsg.core.data.media.PhotoStore
import app.ottermsg.core.data.messaging.ConversationStore
import app.ottermsg.core.data.messaging.MessageRepository
import app.ottermsg.core.data.registration.NodeConnector
import app.ottermsg.core.data.registration.Registrar
import app.ottermsg.core.data.registration.Registration
import app.ottermsg.core.data.registration.TransportConnector
import app.ottermsg.core.data.sync.SyncEngine
import app.ottermsg.core.database.OtterDatabase
import app.ottermsg.core.database.key.KeystoreKeyWrapper
import app.ottermsg.core.data.network.RoomEndpointStats
import app.ottermsg.core.data.network.RoomNetLog
import app.ottermsg.core.network.EndpointStats
import app.ottermsg.core.network.NetLog
import app.ottermsg.core.network.NodeSelector
import app.ottermsg.core.network.OkHttpTransport
import app.ottermsg.core.network.Transport
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    @Provides fun clientIdentity(i: app.ottermsg.core.data.sync.RuntimeClientIdentity): app.ottermsg.core.data.sync.ClientIdentity = i // D165
    @Provides fun clock(): Clock = Clock { System.currentTimeMillis() }
    @Provides @Singleton fun transport(): Transport = OkHttpTransport()
    @Provides @Singleton fun endpointStats(s: RoomEndpointStats): EndpointStats = s
    @Provides @Singleton fun netLog(l: RoomNetLog): NetLog = l
    @Provides @Singleton fun nodeSelector(transport: Transport, stats: EndpointStats, clock: Clock, netLog: NetLog): NodeSelector =
        NodeSelector(transport, stats, clock::now, netLog = netLog)
    @Provides @Singleton fun connector(selector: NodeSelector): NodeConnector = TransportConnector(selector)
    @Provides @Singleton fun seedVault(): SeedVault = SeedVault(KeystoreKeyWrapper("otter_seed_kek"))
    @Provides @Singleton @ApplicationScope fun appScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Provides fun appLockStore(s: SettingsAppLockStore): AppLockStore = s
    @Provides fun pinHasher(): PinHasher = Argon2PinHasher
    @Provides fun onlineApi(engine: SyncEngine): OnlineApi = engine
    @Provides fun registrar(r: Registration): Registrar = r
    @Provides fun restorer(r: app.ottermsg.core.data.backup.RestoreManager): app.ottermsg.core.data.backup.Restorer = r
    @Provides fun conversationStore(r: MessageRepository): ConversationStore = r
    @Provides fun pinStore(r: app.ottermsg.core.data.pins.PinRepository): app.ottermsg.core.data.pins.PinStore = r
    @Provides fun personFinder(f: app.ottermsg.core.data.directory.RealPersonFinder): app.ottermsg.core.data.directory.PersonFinder = f
    @Provides fun groupStore(r: GroupRepository): GroupStore = r
    @Provides fun networkInfo(n: AndroidNetworkInfo): NetworkInfo = n
    @Provides fun appDirs(d: app.ottermsg.core.data.platform.AndroidAppDirs): app.ottermsg.core.data.platform.AppDirs = d
    @Provides fun currentNetwork(n: app.ottermsg.core.data.network.AndroidCurrentNetwork): app.ottermsg.core.data.network.CurrentNetwork = n
    @Provides fun networkMonitor(n: app.ottermsg.core.data.sync.AndroidNetworkMonitor): app.ottermsg.core.data.sync.NetworkMonitor = n
    @Provides fun photoStore(r: MediaRepository): PhotoStore = r
    @Provides fun fileStore(r: MediaRepository): app.ottermsg.core.data.media.FileStore = r
    @Provides fun fileSender(r: MessageRepository, @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context): app.ottermsg.core.data.media.FileSender =
        app.ottermsg.core.data.media.UriFileSender(r, context.contentResolver)
    @Provides fun gallerySink(g: app.ottermsg.core.data.media.GallerySaver): app.ottermsg.core.data.media.GallerySink = g
    @Provides fun fileSealer(): app.ottermsg.core.data.media.FileSealer = app.ottermsg.core.data.media.FileSealer()
    @Provides fun fileShareCheck(): app.ottermsg.core.data.media.FileShareCheck = app.ottermsg.core.data.media.FileShareCheck(
        mimes = app.ottermsg.core.data.media.AndroidMimeTypes, thumbs = app.ottermsg.core.data.media.AndroidThumbDecoder)
    @Provides fun mimeTypes(): app.ottermsg.core.data.media.MimeTypes = app.ottermsg.core.data.media.AndroidMimeTypes
    @Provides fun photoPrep(p: app.ottermsg.core.data.media.AndroidPhotoPrep): app.ottermsg.core.data.media.PhotoPrep = p
    @Provides fun exifStripper(): app.ottermsg.core.data.media.ExifStripper = app.ottermsg.core.data.media.AndroidExifStripper
    @Provides fun freeSpace(@dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context): app.ottermsg.core.data.media.FreeSpace =
        app.ottermsg.core.data.media.FreeSpace { android.os.StatFs(context.filesDir.path).availableBytes }
    @Provides @CacheDir fun cacheDir(@dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context): java.io.File =
        context.cacheDir
    @Provides fun updateDownloader(u: app.ottermsg.core.data.news.ApkUpdater): app.ottermsg.core.data.news.UpdateDownloader = u
    @Provides fun callInbox(m: app.ottermsg.core.data.calls.CallManager): app.ottermsg.core.data.calls.CallInbox = m
    @Provides fun callStarter(m: app.ottermsg.core.data.calls.CallManager): app.ottermsg.core.data.calls.CallStarter = m
    @Provides fun callTransport(s: app.ottermsg.core.data.calls.CallSignaling): app.ottermsg.core.data.calls.CallTransport = s
    @Provides fun callLink(l: app.ottermsg.core.data.calls.SyncCallLink): app.ottermsg.core.data.calls.CallLink = l
    @Provides fun transferLink(l: app.ottermsg.core.data.media.EngineTransferLink): app.ottermsg.core.data.media.TransferLink = l
    @Provides fun sharedMedia(m: app.ottermsg.core.data.media.SharedMedia): app.ottermsg.core.data.media.SharedMediaSource = m
    @Provides fun newsKeys(m: app.ottermsg.core.data.sync.ManifestUpdater): app.ottermsg.core.data.sync.NewsKeys = m
    @Provides fun sigContexts(m: app.ottermsg.core.data.sync.ManifestUpdater): app.ottermsg.core.data.sync.SigContexts = m
}
