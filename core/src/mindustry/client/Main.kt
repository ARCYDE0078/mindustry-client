package mindustry.client

import arc.*
import arc.graphics.*
import arc.math.*
import arc.math.geom.*
import arc.struct.*
import arc.util.*
import mindustry.*
import mindustry.client.communication.*
import mindustry.client.crypto.*
import mindustry.client.navigation.*
import mindustry.client.utils.*
import mindustry.core.*
import mindustry.entities.units.*
import mindustry.game.*
import mindustry.game.Teams.*
import mindustry.gen.*
import mindustry.input.*
import mindustry.ui.fragments.*
import agzam4.AgzamMod
import eui.EUIMod
import mi2u.MI2UMod
import qol.QolSuiteMod
import qolc.QolControlMod
import sectorstats.CampaignUtilsMod
import scheme.SchemeSizeMod
import mindustrytool.MindustryToolMod
import mobilepause.MobilePauseMod
import java.nio.file.Files
import java.security.cert.*
import java.util.Timer
import java.util.concurrent.*
import kotlin.concurrent.*
import kotlin.math.*
import kotlin.random.Random

object Main : ApplicationListener {
    private lateinit var communicationSystem: SwitchableCommunicationSystem
    private lateinit var communicationClient: Packets.CommunicationClient
    private var dispatchedBuildPlans = mutableListOf<BuildPlan>()
    private val buildPlanInterval = Interval()
    val tlsPeers = CopyOnWriteArrayList<Pair<Packets.CommunicationClient, TlsCommunicationSystem>>()
    lateinit var keyStorage: KeyStorage
    lateinit var signatures: Signatures
    val ntp = NTP()
    private var planSendTime = 0L
    private var isSendingPlans = false

    /**
     * Инстанцирует вшитый компонент, если он включён в [ComponentBoot]. Конструкторы компонентов делают реальную
     * работу (EUIMod строит ~25 объектов, HeliumMod грузит HeBinds и ScreenSampler), а Main.init крутится в
     * ClientLauncher.update() без try/catch: любой throw оттуда не пускал игру в меню, и выключить компонент
     * можно было только руками правя settings.bin. Теперь упавший компонент просто не поднимается.
     */
    private inline fun guarded(id: String, block: () -> Unit) {
        if (!ComponentBoot.enabled(id)) return
        try {
            block()
        } catch (t: Throwable) {
            Log.err("[boot] component @ failed to construct, skipping it", id)
            Log.err(t)
        }
    }

    /** Run on client load. */
    override fun init() {
        val start = Time.nanos()

        // sonka: ПЕРВЫМ делом, до любого мода: загрузка класса фиксирует «свежая ли установка» (на ней настройки модов
        // выключены - см. FirstRun); позже какой-нибудь мод уже мог бы прочитать свой дефолт true
        FirstRun.init()

        // sonka: в ванильном виде (VanillaLook) вшитые моды и наши фичи не стартуют вовсе - ни окон, ни слушателей
        if (!VanillaLook.on) loadModsAndExtras()

        // Защита от AIOOBE в Events.fire(Enum) форка (см. javadoc EventsOverflowGuard) нужна ВСЕМ, а не только
        // тем, у кого включён qol: раньше её ставил QolSuiteMod, и с выключенным qol она пропадала. Регистрируем
        // здесь, после конструкторов компонентов, чтобы хендлер отработал позже их собственных ClientLoadEvent.
        Events.on(EventType.ClientLoadEvent::class.java) {
            try { qol.core.EventsOverflowGuard.install() } catch (t: Throwable) { Log.err(t) }
        }

        if (Core.app.isDesktop && !VanillaLook.on) {
            communicationSystem = SwitchableCommunicationSystem(BlockCommunicationSystem, PluginCommunicationSystem) // FINISHME: Profile this, it takes ~40ms which it really shouldn't
            communicationSystem.init()

            keyStorage = KeyStorage(Core.settings.dataDirectory.file())
            signatures = Signatures(keyStorage, ntp.clock)
        } else {
            keyStorage = KeyStorage(Files.createTempDirectory("keystorage").toFile())
            communicationSystem = SwitchableCommunicationSystem(DummyCommunicationSystem(mutableListOf()))
            communicationSystem.init()
        }

        communicationClient = Packets.CommunicationClient(communicationSystem)

        Navigation.navigator = AStarNavigatorOptimised // Man this class is heavy, it takes ~10ms to load

        // ванильный вид: ничего не спрашиваем у сервера и не слушаем чужие клиентские передачи
        if (VanillaLook.on) return

        Events.on(EventType.WorldLoadEvent::class.java) {
            if (!Vars.net.client()) { // This is so scuffed but shh
                setPluginNetworking(false)
                CommandCompletion.reset(true)
                NetServer.serverPacketReliable(Vars.player, "fooCheck", "") // Call locally
            }
            dispatchedBuildPlans.clear()
        }

        Events.on(EventType.ServerJoinEvent::class.java) {
            setPluginNetworking(false)
            CommandCompletion.reset(true)
            if (!Server.current.ghost) Call.serverPacketReliable("fooCheck", "") // Request version info FINISHME: The server should just send this info on join
        }

        /** @since v1 Checks for the presence of the foo plugin on the server */
        Vars.netClient.addPacketHandler("fooCheck") { version ->
            if (Server.current.ghost) return@addPacketHandler

            Log.debug("Server using client plugin version $version")
            if (!Strings.canParsePositiveFloat(version)) return@addPacketHandler

            ClientVars.pluginVersion = Strings.parseFloat(version)
        }

        /** @since v2 Toggles the state of plugin networking */
        Vars.netClient.addPacketHandler("fooTransmissionEnabled") { e ->
            val enabled = e.toBoolean()
            Log.debug("Server set transmissions to: $enabled")
            setPluginNetworking(enabled)
        }

        communicationClient.addListener { transmission, senderId ->
            when (transmission) {
                is BuildQueueTransmission -> {
                    if (senderId == communicationSystem.id) return@addListener
                    val path = Navigation.currentlyFollowing as? BuildPath ?: return@addListener
                    // sonka (заплатка из GL): только планы игроков своей команды и никогда разборка - раньше любой
                    // игрок сервера мог подсунуть планы и заставить включившего network assist сносить собственную базу
                    if (!sonkaextras.fd.NetworkTrust.trustedSender(Groups.player.getByID(senderId), Vars.player)) return@addListener
                    if (path.queues.contains(path.networkAssist)) {
                        val positions = IntSet()
                        for (plan in path.networkAssist) positions.add(Point2.pack(plan.x, plan.y))

                        for (plan in transmission.plans.sortedByDescending { it.dst(Vars.player) }) {
                            if (path.networkAssist.size > 1000) return@addListener  // too many plans, not accepting new ones
                            if (!sonkaextras.fd.NetworkTrust.acceptablePlan(plan)) continue
                            if (positions.contains(Point2.pack(plan.x, plan.y))) continue
                            path.networkAssist.add(plan)
                        }
                    }
                }

                is TlsRequestTransmission -> {
                    val cert = keyStorage.cert() ?: return@addListener
                    if (transmission.destinationSN != cert.serialNumber) return@addListener

                    val key = keyStorage.key() ?: return@addListener
                    val chain = keyStorage.chain() ?: return@addListener
                    val expected = keyStorage.findTrusted(transmission.sourceSN) ?: return@addListener

                    val peer = TlsClientHolder(cert, chain, expected, key)
                    val comms = TlsCommunicationSystem(peer, communicationClient, cert)
                    val commsClient = Packets.CommunicationClient(comms)

                    registerTlsListeners(commsClient, comms)

                    tlsPeers.add(Pair(commsClient, comms))
                }

                // tls peers handle data transmissions internally

                is SignatureTransmission -> {
                    var isValid = check(transmission)

                    next(EventType.PlayerChatEventClient::class.java, repetitions = 3) {
                        if (isValid) return@next
                        isValid = check(transmission)
                    }
                }

                is CommandTransmission -> {
                    transmission.type ?: return@addListener
                    if (transmission.verify()) transmission.type.lambda(transmission)
                }

                is ClientMessageTransmission -> {
                    if (senderId != Vars.player.id) transmission.addToChatfrag()
                }

                is PrivateMessageTransmission -> PrivateChatBackend.receivePrivate(transmission, senderId)

                is ImageTransmission -> {
                    Log.debug("Received image transmission")
                    findMessage(transmission.message)?.run { attachments.add(Texture(transmission.image)).shrink() }
                    transmission.image.dispose()
                }

                is SchematicTransmission -> {
                    transmission.addToChat()
                }

                // Код процессоров чужих планов (sonka): слушатели канала зовут нас не с главного потока, а кэш/очередь
                // ProcessorShare - состояние главного потока, поэтому переносим обработку туда.
                is ProcessorConfigTransmission -> Core.app.post { sonkaextras.ProcessorShare.handle(transmission, senderId) }
            }
        }

        Log.debug("Main in @ms", Time.millisSinceNanos(start))
    }

    /** Вшитые моды и sonkaextras: всё здесь только вешает слушатели и должно отработать до ClientLoadEvent. */
    private fun loadModsAndExtras() {
        // sonka's qol-suite, baked in as native code rather than a loadable mod - this is where
        // TileRecords.init() used to sit before the antigrief cut, i.e. the earliest point that
        // reliably runs before mods.eachClass(Mod::init) and Events.fire(ClientLoadEvent) further
        // down the ApplicationCore.update() listener-init loop (see ClientLauncher.update()).
        // QolSuiteMod's constructor only registers Events.on(...) listeners, so it must be
        // instantiated before ClientLoadEvent actually fires.
        guarded("qol") { QolSuiteMod() }

        // sonka's Extended UI++, baked in the same way and for the same reason - see EUIMod's own
        // javadoc for the settings-category/self-disable-guard rationale.
        guarded("eui") { EUIMod() }

        // sonka's "Campaign Utils" (sector production stats + no-landing sector preview), baked in the
        // same way and for the same reason - see CampaignUtilsMod's own javadoc.
        guarded("campaignutils") { CampaignUtilsMod() }

        // Port of the third-party "QoL Control" mod's REMAINDER (v7.12) (most of it already exists as
        // qol-suite/EUI/native features) - see QolControlMod's javadoc for the full inventory.
        guarded("qolc") { QolControlMod() }

        // Port of the third-party "MI2-Utilities Java" mod (BlackDeluxeCat, v1.16.2) - Mindow2
        // window framework, zone/distribution rendering, Core Info, FullAI, Logic Helper etc.
        // See MI2UMod's javadoc for the adaptation notes and the self-disable guard.
        guarded("mi2u") { MI2UMod() }

        // Port of the third-party "Agzam's Mod" (Agzam4, v160.7.b) REMAINDER - industry calculator,
        // processor/display generators, unit spawner, AFK auto-reply, custom light render, unlocks,
        // chat gradient. See AgzamMod's javadoc for the full skip-list (most of the mod already
        // exists natively or via qol/eui/mi2u).
        guarded("agzam4") { AgzamMod() }

        // Port of the third-party "Scheme Size Port" mod (00SunRay00/RE2b2m22 v3.0.0) REMAINDER -
        // admin tools (unit spawn/team switch/effects/items/teleport), Rule Setter, building tools
        // (fill/square/circle/replace/chain-remove/power-connect), schematic layers, renderer
        // extras (x-ray/grid/ruler), wave-approaching alert. See SchemeSizeMod's javadoc for the
        // full skip-list (schematic limit, CLaJ, image parser etc. already exist natively).
        SchemeSizeMod()

        // Port of the third-party "Mindustry Tool" mod (Sharlotte/MindustryVN v4.58.6-v8) - the
        // mindustry-tool.com integrations: content browser (schematics+maps with tag/planet/sort
        // filters), site login, global cross-server chat with translation (their API/Gemini/DeepL),
        // Player Connect relay rooms, plus smart drill/smart upgrade, quick-access HUD, custom menu
        // background, custom music and a time control bar. See MindustryToolMod's javadoc for the
        // full skip-list (autoplay, god mode and every visualizer already exist natively or via
        // mi2u/eui/scheme/qol).
        guarded("mindustrytool") { MindustryToolMod() }

        // sonka: уведомление о незапитанном начале протянутой цепочки труб/конвейеров
        // (sonkaextras.ChainWarn - см. его javadoc). Как и моды выше, init() только вешает
        // слушатели и должен отработать до фаера ClientLoadEvent.
        sonkaextras.ChainWarn.init()

        // sonka: рестарт сектора / автоснапшот на старте волны для кнопки «Повторить волну»
        // (sonkaextras.CampaignRetry - см. его javadoc)
        sonkaextras.CampaignRetry.init()

        // sonka: свои названия блокам/настройкам (sonkaextras.BundleOverrides + редактор в настройках);
        // сама подмена бандла делается из Mods.loadBundles(), здесь - только повтор на ClientLoadEvent
        sonkaextras.BundleOverrides.init()

        // sonka: отмотка времени в песочнице на хоткей (sonkaextras.TimeRewind - см. его javadoc)
        sonkaextras.TimeRewind.init()

        // sonka: метка над юнитом с ником последнего управлявшего им игрока (sonkaextras.LastController)
        sonkaextras.LastController.init()
        // sonka: общий выключатель автоматики юнитов и приоритет тиммейтов (qol.core.UnitAutomation)
        qol.core.UnitAutomation.init()

        // sonka+Amie: «анти-груша» - прозрачные ники игроков делаются видимыми (sonkaextras.AntiGrusha)
        sonkaextras.AntiGrusha.init()
        sonkaextras.AntiSplash.init()
        sonkaextras.TurretDrain.init()
        // sonka: клиент как «мозг» процессоров - переписывает код процессоров-исполнителей на лету
        // (sonkaextras.procdriver: Рябь «только по заряженным турелям», «умное» Знамение) и курсор-мимик
        sonkaextras.procdriver.ProcDriver.init()
        sonkaextras.CursorMimic.init()

        // sonka: подсветка процессоров под курсором и статус процессоров на карте - порт из клиента fk4b
        // (sonkaextras.fd.ProcessorUse / ProcessorStatus, только чтение и рисование)
        sonkaextras.fd.ProcessorUse.init()
        sonkaextras.fd.ProcessorStatus.init()
        // sonka: радар угроз - стрелки на группы врагов за краем экрана и оповещения (sonkaextras.fd.ThreatRadar)
        sonkaextras.fd.ThreatRadar.init()
        // sonka: улучшение блоков в выделенной области (sonkaextras.fd.AreaUpgrade)
        sonkaextras.fd.AreaUpgrade.init()
        // sonka: обрыв в палитре редактора карт + ручные стороны (sonkaextras.fd.CliffEditor), по умолчанию выключено
        sonkaextras.fd.CliffEditor.init()
        // sonka: авторасстановка буров на жилу (sonkaextras.fd.AutoDrillPlacer)
        sonkaextras.fd.AutoDrillPlacer.init()
        // sonka: прилипание цели добычи к ближайшей руде (sonkaextras.fd.OreAdsorb)
        sonkaextras.fd.OreAdsorb.init()
        // sonka: неподвижная линия пути волны и живой HP волны слева сверху (sonkaextras.fd.WavePath / WaveHealth)
        sonkaextras.fd.WavePath.init()
        sonkaextras.fd.WaveHealth.init()
        // sonka: прогноз следующей волны - выдержит ли оборона (sonkaextras.fd.WaveForecast), по умолчанию выключен
        sonkaextras.fd.WaveForecast.init()
        // sonka: трассировка лент/труб под курсором (sonkaextras.fd.TransportScan), по умолчанию выключена;
        // раскраска энергосетей на миникарте рисуется из MinimapRenderer (sonkaextras.fd.PowerGrids)
        sonkaextras.fd.TransportScan.init()
        // sonka: «помогать строителям» для нова/вела и других типов (sonkaextras.fd.BuilderAssist), по умолчанию выключено
        sonkaextras.fd.BuilderAssist.init()

        // sonka: «что нового» после обновления - заметки релизов custom-b(M..N] с GitHub
        // (sonkaextras.WhatsNew, правила показа в его javadoc); тоже только вешает слушатель
        sonkaextras.WhatsNew.init()

        // sonka: единый список хоткеев всех пакетов по F2 (sonkaextras.hotkeys.HotkeysDialog)
        sonkaextras.hotkeys.HotkeysDialog.init()

        // sonka: профили кампании - только стартовая сверка маркера активного профиля с settings
        // (sonkaextras.campaign.CampaignProfiles, раздел «Маркер» в javadoc); сам диалог - по кнопкам
        sonkaextras.campaign.CampaignProfiles.init()

        // Port of the third-party "Helium" mod (EB-wilson, beta-1.7) SELECTION - gauss-blur UI
        // background, quick block palette in the placement panel, reworked mods manager/browser.
        // Attack/effect range outlines and shield stacks deliberately skipped (sonka's call) -
        // see HeliumMod's javadoc for the adaptation notes and the self-disable guard.
        guarded("helium") { helium.HeliumMod() }

        // Port of the third-party "Extra Editor" mod (KlasterX, v1.0) - MAP EDITOR utilities:
        // tile copy/cut/paste with rotate/flip and ghost preview, custom brush shapes, block
        // replace mode, advanced grid, undo list with per-operation revert. Lives entirely
        // inside MapEditorDialog - see ExtraEditorMod's javadoc for the adaptation notes.
        guarded("extraeditor") { extraeditor.ExtraEditorMod() }

        // Port of the third-party "New Console Hardline" mod (Mnemotechnician/SMOLKEYS, v2.3) -
        // advanced JS console: syntax-highlighting code editor, log panel, execution history,
        // saved scripts, event-driven autorun and a file browser. Coexists with the native F8
        // console (shared JS scope) - see NewConsoleMod's javadoc for the adaptation notes.
        guarded("newconsole") { newconsole.NewConsoleMod() }

        // Port of the third-party "PatchEditor" mod (minRi2/Dustdustry, v1.18) - in-game GUI
        // for the NATIVE v8 content-patch system (mindustry.mod.DataPatcher): visual patch
        // editing with a field tree, notes, selectors, undo/redo and HJSON/JSON export. Mounts
        // into the pause menu and the map assets dialog - see Main's javadoc (dustdustry
        // package) for the adaptation notes.
        guarded("patcheditor") { dustdustry.patcheditor.Main() }

        // Port of the third-party "Mapping Utilities" mod (ApsZoldat, v1.9) - MAP EDITOR dialog
        // extensions: hidden map rules (fog colors, border darkness, drag, Env flags, any-team
        // rules 0-255, mode name, mission...), planet-background editor, better banned/revealed
        // content dialogs (planet tab filter), map resize limit bypass. Its own WIP editor is
        // disabled upstream and skipped - see MappingUtilitiesMod's javadoc.
        guarded("mu") { mu.MappingUtilitiesMod() }

        // Port of the third-party "Testing Utilities" mod (MEEPofFaith, v69.10) IN FULL - sandbox
        // panel in the bottom-left HUD corner (BLUI): unit spawner + wave picker, block placer,
        // in-game terrain painter, status effects, world/weather menu, sandbox toggle, fill/dump
        // core, team changer, heal/invincibility, clone/self-destruct, light switch, Alt+click
        // teleport; plus the Interp visualizer and the sound room. Overlaps with scheme admin
        // tools / agzam4 spawner are kept on purpose - sonkaextras.AdminPanel lets sonka pick
        // which HUD panel is shown. See TestUtilsMod's javadoc for the inventory and skip-list.
        guarded("testing") { testing.TestUtilsMod() }

        // Port of the third-party "Too Many Items" mod (EB-wilson, v3.3, Kotlin) - NEI/JEI-style
        // recipe browser (what produces X / where X is used / what a factory does, all vanilla
        // block types parsed, mod recipe API kept) plus the Schematic Calculator (recipe-graph
        // planner with balancing, statistics, PNG/text export). UniverseKit markdown/reflection
        // replaced by client StupidMarkupParser/arc Reflect - see TooManyItems' KDoc.
        guarded("tmi") { tmi.TooManyItems() }

        // Port of the third-party "Mobile Pause" mod (Promiha27/ARCYDE, mobile-pause v1.2) -
        // map-screenshot button next to the mobile pause button. The mod's actual pause-button
        // fix was applied directly to HudFragment.java instead (root engine bug, not a mod
        // feature) - see MobilePauseMod's javadoc for the full story and self-disable guard.
        guarded("mobilepause") { MobilePauseMod() }
    }

    private fun findMessage(id: Short): ChatFragment.ChatMessage? {
        val ending = InvisibleCharCoder.encode(id.toBytes())
        return Vars.ui.chatfrag.messages.lastOrNull { it.unformatted?.endsWith(ending) == true }
    }

    /** @return if it's done or not, NOT if it's valid */
    private fun check(transmission: SignatureTransmission): Boolean {
        fun invalid(msg: ChatFragment.ChatMessage, cert: X509Certificate?) {
            msg.sender = cert?.run { keyStorage.aliasOrName(this) }?.stripColors()?.run {
                if (Core.settings.getBool("showclientmsgsendername")) "$this (${msg.sender}[white])" else this
            }?.plus("[scarlet] impersonator") ?: "Verification failed"
            msg.backgroundColor = ClientVars.invalid
            msg.prefix = "${Iconc.cancel} ${msg.prefix} "
            msg.format()
        }

        val msg = findMessage(transmission.messageId) ?: return false

        if (!msg.message.endsWith(msg.unformatted)) { invalid(msg, null); Log.debug("Does not end with unformatted!") }

        if (!Core.settings.getBool("highlightcryptomsg")) return true
        if (!::signatures.isInitialized) return true // на Android Signatures не создаётся (см. init), проверять нечем
        val output = signatures.verifySignatureTransmission(msg.unformatted.encodeToByteArray(), transmission)

        return when (output.first) {
            Signatures.VerifyResult.VALID -> {
                msg.sender = output.second?.run { keyStorage.aliasOrName(this) }.plus(if (Core.settings.getBool("showclientmsgsendername")) " (${msg.sender}[white])" else "")
                msg.backgroundColor = if(keyStorage.builtInCerts.contains(output.second)) ClientVars.developerMsgBackground else ClientVars.verified
                msg.prefix = "${Iconc.ok} ${msg.prefix}"
                msg.findCoords()
                msg.findLinks()
                msg.format()
                true
            }
            Signatures.VerifyResult.INVALID -> {
                invalid(msg, output.second)
                true
            }
            Signatures.VerifyResult.UNKNOWN_CERT -> {
                true
            }
        }
    }

    fun sign(content: String): String {
        if (content.startsWith("/") && !(content.startsWith("/t ") || content.startsWith("/a ")) ||
            ((content == "y" || content == "n") && Darkdustry())) return content

        // На Android signatures не инициализируется (BC/ed448 там недоступен), и без этой проверки КАЖДОЕ обычное
        // сообщение чата падало с UninitializedPropertyAccessException; подписи просто не добавляем
        if (!::signatures.isInitialized) return content

        val msgId = Random.nextBits(16).toShort()
        val contentWithId = content + InvisibleCharCoder.encode(msgId.toBytes())

        communicationClient.send(signatures.signatureTransmission(
            NetClient.processCoords(contentWithId.replace("^/[t|a] ".toRegex(), ""), false).encodeToByteArray(),
            communicationSystem.id,
            msgId) ?: return contentWithId)

        return contentWithId
    }

    /** Run once per frame. */
    override fun update() {
        communicationClient.update()

        if (Core.scene.keyboardFocus == null && Core.input?.keyTap(Binding.sendBuildQueue) == true) {
            ClientVars.dispatchingBuildPlans = !ClientVars.dispatchingBuildPlans
        }

        if (ClientVars.dispatchingBuildPlans && Vars.player.unit() != null) {
            if (!Vars.net.client()) Vars.player.unit().plans.each { if (BuildPlanCommunicationSystem.isNetworking(it)) return@each; addBuildPlan(it) } // Player plans -> block ghosts in single player
            if (!isSendingPlans && !communicationClient.inUse && Groups.player.size() > 1 && buildPlanInterval.get(max(5 * 60f, planSendTime / 16.666f + 3 * 60))) sendBuildPlans()
        }

        for (peer in tlsPeers) {
            if (peer.second.isClosed) tlsPeers.remove(peer)
            peer.second.update()
            peer.first.update()
        }
    }

    fun connectTls(dstCert: X509Certificate, onFinish: ((Packets.CommunicationClient) -> Unit)? = null, onError: (() -> Unit)? = null) {
        val cert = keyStorage.cert() ?: return
        val key = keyStorage.key() ?: return
        val chain = keyStorage.chain() ?: return

        val peer = TlsServerHolder(cert, chain, dstCert, key)
        val comms = TlsCommunicationSystem(peer, communicationClient, cert)

        val commsClient = Packets.CommunicationClient(comms)
        registerTlsListeners(commsClient, comms)

        peer.onHandshakeFinish = {
            onFinish?.invoke(commsClient)
        }

        communicationClient.send(TlsRequestTransmission(cert.serialNumber, dstCert.serialNumber), onError = onError)
        Timer().schedule(500L) { tlsPeers.add(Pair(commsClient, comms)) }
    }

    fun setPluginNetworking(enable: Boolean) {
        if (!enable) ClientVars.pluginVersion = -1F
        when {
            enable -> {
                communicationSystem.activeCommunicationSystem = PluginCommunicationSystem
            }
            Core.app?.isDesktop == true -> {
                communicationSystem.activeCommunicationSystem = BlockCommunicationSystem
            }
            else -> {
                communicationSystem.activeCommunicationSystem = DummyCommunicationSystem(mutableListOf())
            }
        }
    }

    fun send(transmission: Transmission, onFinish: Runnable? = null) {
        communicationClient.send(transmission, onFinish)
    }

    /** Есть ли реальный канал связи (плагин сервера или блоки): на Android без плагина стоит заглушка, куда можно слать сколько угодно - никто не услышит. */
    fun hasRealChannel() = communicationSystem.activeCommunicationSystem !is DummyCommunicationSystem

    /** Как [send], но с колбэком на «нет канала связи» (нет блока сообщения/процессора и плагина). Отдельным именем: хвостовая лямбда [send] - это onFinish. */
    fun sendOrFail(transmission: Transmission, onFinish: Runnable?, onError: Runnable?) {
        communicationClient.send(transmission, onFinish, if (onError == null) null else ({ onError.run() }))
    }

    private val mimicTmp = Vec2()

    /** Uses [Tmp.v1], do not cache returned vec or call this function on non-main thread. */
    fun floatEmbed(): Vec2 {
        val show = Core.settings.getBool("displayasuser")
        val unit = Vars.player.unit()
        if(Vars.player.dead() || unit == null) return Tmp.v1.set(0F, 0F) // при входе на сервер юнита ещё нет
        // ванильный вид: никаких меток клиента в прицеле, чужие клиенты видят обычного игрока
        if (VanillaLook.on) return Tmp.v1.set(unit.aimX, unit.aimY)
        // hidecursor: пока не стреляем, другим игрокам уходит позиция юнита вместо реального курсора (локальный aim не трогаем)
        val hide = Core.settings.getBool("hidecursor") && !Vars.player.shooting
        // точка прицела в самом юните = угол 0 (вправо), сервер по ней разворачивает юнита и он дёргается;
        // поэтому прячем курсор точкой впереди юнита по его текущему курсу - поворот не меняется
        var aimX = if (hide) unit.x + Angles.trnsx(unit.rotation, 4f * Vars.tilesize) else unit.aimX
        var aimY = if (hide) unit.y + Angles.trnsy(unit.rotation, 4f * Vars.tilesize) else unit.aimY
        // курсор-мимик (sonkaextras.CursorMimic): иногда курсор для других летает у врага/вражеского ядра; сам считает и плавность, и «отпустить при стрельбе»
        if (sonkaextras.CursorMimic.apply(aimX, aimY, mimicTmp)) { aimX = mimicTmp.x; aimY = mimicTmp.y }
        // sonka (из fk4b): «умная прозрачность» шлёт тот же флаг ASSISTING, что и настоящий помощник (AssistPath)
        val assist = sonkaextras.fd.SmartTransparency.sendAssistFlag(Navigation.currentlyFollowing is AssistPath)
        return when {
            Vars.player.dead() -> Tmp.v1.set(0F, 0F)
            Server.current.ghost -> Tmp.v1.set(aimX, aimY)
            assist && show ->
                Tmp.v1.set(
                    FloatEmbed.embedInFloat(aimX, ClientVars.FOO_USER),
                    FloatEmbed.embedInFloat(aimY, ClientVars.ASSISTING)
                )
            assist ->
                Tmp.v1.set(
                    FloatEmbed.embedInFloat(aimX, ClientVars.ASSISTING),
                    FloatEmbed.embedInFloat(aimY, ClientVars.ASSISTING)
                )
            show ->
                Tmp.v1.set(
                    FloatEmbed.embedInFloat(aimX, ClientVars.FOO_USER),
                    FloatEmbed.embedInFloat(aimY, ClientVars.FOO_USER)
                )
            else -> Tmp.v1.set(aimX, aimY)
        }
    }

    private fun sendBuildPlans(num: Int = 500) {
        var count = 0
        val unit = Vars.player.unit() ?: return
        val toSend = unit.plans.toList().takeLastWhile { !BuildPlanCommunicationSystem.isNetworking(it) && count++ < num }.toTypedArray()
        if (toSend.isEmpty()) return
        isSendingPlans = true
        val start = Time.millis()
        communicationClient.send(BuildQueueTransmission(toSend), { isSendingPlans = false; planSendTime = Time.timeSinceMillis(start) })
        dispatchedBuildPlans.addAll(toSend)
    }

    /** Singleplayer/host use only */
    private fun addBuildPlan(plan: BuildPlan) {
        if (plan.breaking) return
        if (plan.isDone) {
            Vars.player.unit().plans.remove(plan)
            return
        }

        val data = Vars.player.team().data()
        for (i in 0 until data.plans.size) {
            val b = data.plans[i]
            if (b.x == plan.x.toShort() && b.y == plan.y.toShort()) {
                data.plans.removeIndex(i)
                break
            }
        }
        data.plans.addFirst(BlockPlan(plan.x, plan.y, plan.rotation.toShort(), plan.block, plan.config))
    }

    private fun registerTlsListeners(commsClient: Packets.CommunicationClient, system: TlsCommunicationSystem) {
        commsClient.addListener { transmission, _ ->
            when (transmission) {
                is MessageTransmission -> {
                    ClientVars.lastCertName = system.peer.expectedCert.readableName
                    Vars.ui.chatfrag.addMessage(transmission.content,
                        keyStorage.aliasOrName(system.peer.expectedCert),
                        ClientVars.encrypted,
                        "[green]${Iconc.ok} [coral][[[white]${keyStorage.aliasOrName(system.peer.expectedCert)}[accent] -> [white]${keyStorage.cert()?.readableName ?: "you"}[coral]]:[white] ",
                        transmission.content
                    ).run { prefix = "${Iconc.ok} $prefix " }
                    PrivateChatBackend.receiveEncrypted(system.peer.expectedCert, transmission.content)
                }

                is CommandTransmission -> {
                    transmission.type ?: return@addListener
                    if (transmission.verify()) transmission.type.lambda(transmission)
                }
            }
        }
    }
}
