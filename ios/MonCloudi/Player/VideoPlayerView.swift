import AVFoundation
import AVKit
import MobileVLCKit
import SwiftUI
import UIKit

private struct VlcTrackChoice: Identifiable {
    let id: Int32
    let name: String
}

private final class VlcPlayerController: NSObject, ObservableObject, VLCMediaPlayerDelegate {
    let mediaPlayer = VLCMediaPlayer()

    @Published var isPlaying = false
    @Published var isBuffering = true
    @Published var errorMessage: String? = nil
    @Published var currentTimeMs: Double = 0
    @Published var durationMs: Double = 0
    @Published var audioTracks: [VlcTrackChoice] = []
    @Published var currentAudioId: Int32 = -1
    @Published var subtitleTracks: [VlcTrackChoice] = []
    @Published var currentSubtitleId: Int32 = -1
    @Published var playbackRate: Float = 1.0

    var onErrorFallback: (() -> Bool)?
    var onPeriodicProgress: ((Double, Double) -> Void)?

    private var pendingResumeSec: Double = 0
    private var pendingSubtitles: [SubtitleTrack] = []
    private var attachedSubtitles = false
    private var lastSavedTick: TimeInterval = 0

    override init() {
        super.init()
        mediaPlayer.delegate = self
    }

    func play(stream: PlayableStream, isLive: Bool, resumeSec: Double, subtitles: [SubtitleTrack]) {
        mediaPlayer.stop()
        errorMessage = nil
        isBuffering = true
        currentTimeMs = 0
        durationMs = 0
        pendingResumeSec = isLive ? 0 : resumeSec
        pendingSubtitles = subtitles
        attachedSubtitles = false

        let media = VLCMedia(url: stream.url)
        var options: [String: Any] = [
            "network-caching": isLive ? 2500 : 1500,
            "avcodec-hw": "any",
            "http-reconnect": true,
            "clock-jitter": 0,
            "clock-synchro": 0,
        ]
        let ua = stream.headers["User-Agent"] ?? stream.headers["user-agent"]
            ?? "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
        options["http-user-agent"] = ua
        if let ref = stream.headers["Referer"] ?? stream.headers["referer"], !ref.isEmpty {
            options["http-referrer"] = ref
        }
        media.addOptions(options)

        mediaPlayer.media = media
        mediaPlayer.rate = playbackRate
        mediaPlayer.play()
    }

    func togglePlayPause() {
        if mediaPlayer.isPlaying {
            mediaPlayer.pause()
            isPlaying = false
        } else {
            mediaPlayer.play()
            isPlaying = true
        }
    }

    func seek(bySeconds delta: Int32) {
        if delta < 0 {
            mediaPlayer.jumpBackward(-delta)
        } else {
            mediaPlayer.jumpForward(delta)
        }
    }

    func seek(fraction: Double) {
        let clamped = Float(min(max(fraction, 0), 1))
        mediaPlayer.position = clamped
        if durationMs > 0 {
            currentTimeMs = Double(clamped) * durationMs
        }
    }

    func setRate(_ rate: Float) {
        playbackRate = rate
        mediaPlayer.rate = rate
    }

    func selectAudio(_ trackId: Int32) {
        mediaPlayer.currentAudioTrackIndex = trackId
        currentAudioId = trackId
    }

    func selectSubtitle(_ trackId: Int32) {
        mediaPlayer.currentVideoSubTitleIndex = trackId
        currentSubtitleId = trackId
    }

    func refreshTracks() {
        let aIds = (mediaPlayer.audioTrackIndexes as? [NSNumber])?.map { $0.int32Value } ?? []
        let aNames = (mediaPlayer.audioTrackNames as? [String]) ?? []
        audioTracks = zip(aIds, aNames).map { VlcTrackChoice(id: $0.0, name: $0.1) }
        currentAudioId = mediaPlayer.currentAudioTrackIndex

        let sIds = (mediaPlayer.videoSubTitlesIndexes as? [NSNumber])?.map { $0.int32Value } ?? []
        let sNames = (mediaPlayer.videoSubTitlesNames as? [String]) ?? []
        subtitleTracks = zip(sIds, sNames).map { VlcTrackChoice(id: $0.0, name: $0.1) }
        currentSubtitleId = mediaPlayer.currentVideoSubTitleIndex
    }

    func stop() {
        if durationMs > 10_000 && currentTimeMs > 5_000 {
            onPeriodicProgress?(currentTimeMs / 1000.0, durationMs / 1000.0)
        }
        mediaPlayer.stop()
        mediaPlayer.drawable = nil
    }

    func mediaPlayerStateChanged(_ aNotification: Notification) {
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            switch self.mediaPlayer.state {
            case .opening, .buffering:
                self.isBuffering = true
            case .playing:
                self.isBuffering = false
                self.isPlaying = true
                if self.pendingResumeSec > 10 {
                    let targetMs = Int32(self.pendingResumeSec * 1000.0)
                    self.pendingResumeSec = 0
                    self.mediaPlayer.time = VLCTime(int: targetMs)
                }
                if !self.attachedSubtitles && !self.pendingSubtitles.isEmpty {
                    self.attachedSubtitles = true
                    for sub in self.pendingSubtitles {
                        self.mediaPlayer.addPlaybackSlave(sub.url, type: .subtitle, enforce: false)
                    }
                }
                self.refreshTracks()
            case .paused:
                self.isPlaying = false
                self.isBuffering = false
            case .error:
                self.isBuffering = false
                self.isPlaying = false
                if self.onErrorFallback?() != true {
                    self.errorMessage = "Impossible de lire ce flux. Essayez une autre source."
                }
            case .ended, .stopped:
                self.isPlaying = false
                self.isBuffering = false
            default:
                break
            }
        }
    }

    func mediaPlayerTimeChanged(_ aNotification: Notification) {
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            let cur = Double(self.mediaPlayer.time.intValue)
            let len = Double(self.mediaPlayer.media?.length.intValue ?? 0)
            if cur >= 0 { self.currentTimeMs = cur }
            if len > 0 { self.durationMs = len }
            self.isBuffering = false
            let now = Date().timeIntervalSince1970
            if len > 10_000 && cur > 5_000 && now - self.lastSavedTick >= 5.0 {
                self.lastSavedTick = now
                self.onPeriodicProgress?(cur / 1000.0, len / 1000.0)
            }
        }
    }
}

private struct VlcVideoSurface: UIViewRepresentable {
    let mediaPlayer: VLCMediaPlayer

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.backgroundColor = .black
        mediaPlayer.drawable = view
        return view
    }

    func updateUIView(_ uiView: UIView, context: Context) {
        if (mediaPlayer.drawable as? UIView) !== uiView {
            mediaPlayer.drawable = uiView
        }
    }
}

struct VideoPlayerView: View {
    let session: PlaySession
    @EnvironmentObject private var store: AppStore
    @Environment(\.dismiss) private var dismiss

    @StateObject private var vlc = VlcPlayerController()
    @State private var avPlayer = AVPlayer()
    @State private var useAvPlayer: Bool = false
    @State private var streamIndex: Int = 0
    @State private var showHud = true
    @State private var showSources = false
    @State private var showTracks = false
    @State private var isScrubbing = false
    @State private var scrubFraction: Double = 0
    @State private var statusMessage: String? = nil

    private var activeStream: PlayableStream? {
        guard !session.streams.isEmpty else { return nil }
        return session.streams[min(streamIndex, session.streams.count - 1)]
    }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()

            if useAvPlayer {
                NativeAVPlayerContainer(player: avPlayer)
                    .ignoresSafeArea()
            } else {
                VlcVideoSurface(mediaPlayer: vlc.mediaPlayer)
                    .ignoresSafeArea()
                    .contentShape(Rectangle())
                    .onTapGesture {
                        withAnimation(.easeInOut(duration: 0.2)) { showHud.toggle() }
                    }
            }

            if !useAvPlayer && vlc.isBuffering && vlc.errorMessage == nil {
                ProgressView()
                    .scaleEffect(1.4)
                    .tint(Color.mcPrimary)
            }

            if !useAvPlayer, let err = vlc.errorMessage {
                VStack(spacing: 14) {
                    Text(err)
                        .font(.headline)
                        .foregroundStyle(.white)
                        .multilineTextAlignment(.center)
                    HStack(spacing: 12) {
                        if session.streams.count > 1 {
                            Button("Changer de source") { showSources = true }
                                .buttonStyle(.borderedProminent)
                                .tint(Color.mcPrimary)
                        }
                        Button("Fermer") { closePlayer() }
                            .buttonStyle(.bordered)
                            .tint(.white)
                    }
                }
                .padding(24)
                .background(Color.mcSurface.opacity(0.95), in: RoundedRectangle(cornerRadius: 16))
                .padding()
            }

            // Full custom touch OSD for universal VLCKit engine (or compact top bar in AVPlayer mode)
            if useAvPlayer || showHud {
                VStack {
                    topBar
                    Spacer()
                    if !useAvPlayer {
                        centerTransport
                        Spacer()
                        bottomControls
                    }
                }
                .transition(.opacity)
            }

            if let msg = statusMessage {
                VStack {
                    Text(msg)
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(.black.opacity(0.8), in: Capsule())
                        .padding(.top, 70)
                    Spacer()
                }
            }
        }
        .statusBarHidden(true)
        .onAppear {
            UIApplication.shared.isIdleTimerDisabled = true
            configureAudioSession()
            useAvPlayer = store.settings.useNativeAvPlayer
            vlc.onPeriodicProgress = { pos, dur in
                if !session.isLive {
                    store.updateProgress(sourceId: session.sourceId, episodeKey: session.episodeKey, positionSec: pos, durationSec: dur)
                }
            }
            vlc.onErrorFallback = {
                if streamIndex + 1 < session.streams.count {
                    streamIndex += 1
                    startPlayback(seekResume: false)
                    return true
                }
                return false
            }
            startPlayback(seekResume: true)
        }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
            stopAllPlayers()
        }
        .sheet(isPresented: $showSources) {
            sourcesSheet
        }
        .sheet(isPresented: $showTracks) {
            tracksSheet
        }
    }

    private var topBar: some View {
        HStack(spacing: 10) {
            Button {
                closePlayer()
            } label: {
                Image(systemName: "xmark")
                    .font(.headline.weight(.bold))
                    .foregroundStyle(.white)
                    .frame(width: 38, height: 38)
                    .background(.black.opacity(0.65), in: Circle())
            }

            VStack(alignment: .leading, spacing: 2) {
                Text(session.title)
                    .font(.headline)
                    .foregroundStyle(.white)
                    .lineLimit(1)
                if let active = activeStream {
                    Text([session.subtitle, active.label, active.quality > 0 ? "\(active.quality)p" : nil, useAvPlayer ? "AVPlayer" : "VLCKit"].compactMap { $0 }.joined(separator: " · "))
                        .font(.caption)
                        .foregroundStyle(.white.opacity(0.78))
                        .lineLimit(1)
                }
            }

            Spacer()

            if !useAvPlayer {
                Button {
                    vlc.refreshTracks()
                    showTracks = true
                } label: {
                    Image(systemName: "captions.bubble.fill")
                        .font(.headline)
                        .foregroundStyle(.white)
                        .frame(width: 38, height: 38)
                        .background(.black.opacity(0.65), in: Circle())
                }
            }

            if session.streams.count > 1 {
                Button {
                    showSources = true
                } label: {
                    Label("\(session.streams.count)", systemImage: "slider.horizontal.3")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 9)
                        .background(.black.opacity(0.65), in: Capsule())
                }
            }

            Menu {
                Button(useAvPlayer ? "Passer sur VLCKit (Universel MKV/TS)" : "Passer sur AVPlayer (AirPlay / PiP)") {
                    stopAllPlayers()
                    useAvPlayer.toggle()
                    startPlayback(seekResume: false)
                }
                if !useAvPlayer {
                    Menu("Vitesse (\(String(format: "%.2gx", vlc.playbackRate)))") {
                        ForEach([Float(0.75), 1.0, 1.25, 1.5, 2.0], id: \.self) { r in
                            Button("\(String(format: "%.2gx", r))") { vlc.setRate(r) }
                        }
                    }
                }
                if let active = activeStream {
                    Divider()
                    Button("Ouvrir dans VLC") { openExternal(scheme: "vlc-x-callback://x-callback-url/stream?url=", stream: active.url) }
                    Button("Ouvrir dans Infuse") { openExternal(scheme: "infuse://x-callback-url/play?url=", stream: active.url) }
                }
            } label: {
                Image(systemName: "ellipsis")
                    .font(.headline)
                    .foregroundStyle(.white)
                    .frame(width: 38, height: 38)
                    .background(.black.opacity(0.65), in: Circle())
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .background(LinearGradient(colors: [.black.opacity(0.85), .clear], startPoint: .top, endPoint: .bottom))
    }

    private var centerTransport: some View {
        HStack(spacing: 36) {
            if !session.isLive {
                Button { vlc.seek(bySeconds: -10) } label: {
                    Image(systemName: "gobackward.10")
                        .font(.system(size: 30, weight: .semibold))
                        .foregroundStyle(.white)
                        .padding(14)
                        .background(.black.opacity(0.55), in: Circle())
                }
            }
            Button { vlc.togglePlayPause() } label: {
                Image(systemName: vlc.isPlaying ? "pause.fill" : "play.fill")
                    .font(.system(size: 36, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 72, height: 72)
                    .background(Color.mcPrimary.opacity(0.9), in: Circle())
            }
            if !session.isLive {
                Button { vlc.seek(bySeconds: 10) } label: {
                    Image(systemName: "goforward.10")
                        .font(.system(size: 30, weight: .semibold))
                        .foregroundStyle(.white)
                        .padding(14)
                        .background(.black.opacity(0.55), in: Circle())
                }
            }
        }
    }

    private var bottomControls: some View {
        VStack(spacing: 6) {
            if session.isLive {
                HStack {
                    Text("● EN DIRECT")
                        .font(.caption.weight(.bold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .background(.red, in: Capsule())
                    Spacer()
                }
            } else if vlc.durationMs > 0 {
                let frac = isScrubbing ? scrubFraction : min(max(vlc.currentTimeMs / vlc.durationMs, 0), 1)
                Slider(
                    value: Binding(
                        get: { frac },
                        set: { scrubFraction = $0 }
                    ),
                    in: 0...1,
                    onEditingChanged: { editing in
                        isScrubbing = editing
                        if !editing { vlc.seek(fraction: scrubFraction) }
                    }
                )
                .tint(Color.mcPrimary)

                HStack {
                    Text(formatClock(ms: isScrubbing ? scrubFraction * vlc.durationMs : vlc.currentTimeMs))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.white)
                    Spacer()
                    Text(formatClock(ms: vlc.durationMs))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.white.opacity(0.75))
                }
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 14)
        .background(LinearGradient(colors: [.clear, .black.opacity(0.9)], startPoint: .top, endPoint: .bottom))
    }

    private var sourcesSheet: some View {
        NavigationStack {
            List {
                ForEach(Array(session.streams.enumerated()), id: \.element.id) { idx, st in
                    Button {
                        streamIndex = idx
                        showSources = false
                        startPlayback(seekResume: false)
                    } label: {
                        HStack {
                            Text(st.label).foregroundStyle(.white)
                            Spacer()
                            if st.quality > 0 {
                                Text("\(st.quality)p").font(.caption.weight(.bold)).foregroundStyle(Color.mcPrimarySoft)
                            }
                            if idx == streamIndex {
                                Image(systemName: "checkmark").foregroundStyle(Color.mcPrimary)
                            }
                        }
                    }
                }
            }
            .navigationTitle("Sources (\(session.streams.count))")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Fermer") { showSources = false } }
            }
        }
        .preferredColorScheme(.dark)
    }

    private var tracksSheet: some View {
        NavigationStack {
            List {
                Section("Pistes audio") {
                    if vlc.audioTracks.isEmpty {
                        Text("Chargement des pistes audio…").foregroundStyle(Color.mcMuted)
                    } else {
                        ForEach(vlc.audioTracks) { track in
                            Button {
                                vlc.selectAudio(track.id)
                                showTracks = false
                            } label: {
                                HStack {
                                    Text(track.name).foregroundStyle(.white)
                                    Spacer()
                                    if track.id == vlc.currentAudioId {
                                        Image(systemName: "checkmark").foregroundStyle(Color.mcPrimary)
                                    }
                                }
                            }
                        }
                    }
                }

                Section("Sous-titres") {
                    Button {
                        vlc.selectSubtitle(-1)
                        showTracks = false
                    } label: {
                        HStack {
                            Text("Désactiver les sous-titres").foregroundStyle(.white)
                            Spacer()
                            if vlc.currentSubtitleId == -1 {
                                Image(systemName: "checkmark").foregroundStyle(Color.mcPrimary)
                            }
                        }
                    }
                    ForEach(vlc.subtitleTracks.filter { $0.id != -1 }) { track in
                        Button {
                            vlc.selectSubtitle(track.id)
                            showTracks = false
                        } label: {
                            HStack {
                                Text(track.name).foregroundStyle(.white)
                                Spacer()
                                if track.id == vlc.currentSubtitleId {
                                    Image(systemName: "checkmark").foregroundStyle(Color.mcPrimary)
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("Audio & Sous-titres")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Fermer") { showTracks = false } }
            }
        }
        .preferredColorScheme(.dark)
    }

    private func configureAudioSession() {
        let audio = AVAudioSession.sharedInstance()
        try? audio.setCategory(.playback, mode: .moviePlayback, options: [])
        try? audio.setActive(true)
    }

    private func startPlayback(seekResume: Bool) {
        guard let active = activeStream else {
            statusMessage = "Aucune source disponible"
            return
        }
        let resume = seekResume ? session.resumeFromSec : 0
        if useAvPlayer {
            vlc.stop()
            var headers = active.headers
            if headers["User-Agent"] == nil {
                headers["User-Agent"] = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
            }
            let asset = AVURLAsset(url: active.url, options: ["AVURLAssetHTTPHeaderFieldsKey": headers])
            avPlayer.replaceCurrentItem(with: AVPlayerItem(asset: asset))
            if !session.isLive && resume > 10 {
                avPlayer.seek(to: CMTime(seconds: resume, preferredTimescale: 600))
            }
            avPlayer.play()
        } else {
            avPlayer.pause()
            avPlayer.replaceCurrentItem(with: nil)
            vlc.play(stream: active, isLive: session.isLive, resumeSec: resume, subtitles: session.subtitles)
        }
    }

    private func stopAllPlayers() {
        if useAvPlayer {
            if !session.isLive, let item = avPlayer.currentItem {
                let pos = avPlayer.currentTime().seconds
                let dur = item.duration.seconds
                if pos.isFinite && dur.isFinite && dur > 10 {
                    store.updateProgress(sourceId: session.sourceId, episodeKey: session.episodeKey, positionSec: pos, durationSec: dur)
                }
            }
            avPlayer.pause()
            avPlayer.replaceCurrentItem(with: nil)
        } else {
            vlc.stop()
        }
    }

    private func closePlayer() {
        stopAllPlayers()
        dismiss()
    }

    private func formatClock(ms: Double) -> String {
        let total = max(0, Int(ms / 1000.0))
        let h = total / 3600
        let m = (total % 3600) / 60
        let s = total % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, s) : String(format: "%d:%02d", m, s)
    }

    private func openExternal(scheme: String, stream: URL) {
        let encoded = stream.absoluteString.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? stream.absoluteString
        if let target = URL(string: "\(scheme)\(encoded)"), UIApplication.shared.canOpenURL(target) {
            stopAllPlayers()
            UIApplication.shared.open(target)
        } else {
            statusMessage = "Application externe non installée sur cet appareil"
        }
    }
}

private struct NativeAVPlayerContainer: UIViewControllerRepresentable {
    let player: AVPlayer

    func makeUIViewController(context: Context) -> AVPlayerViewController {
        let vc = AVPlayerViewController()
        vc.player = player
        vc.showsPlaybackControls = true
        vc.allowsPictureInPicturePlayback = true
        return vc
    }

    func updateUIViewController(_ uiViewController: AVPlayerViewController, context: Context) {
        if uiViewController.player !== player {
            uiViewController.player = player
        }
    }
}
