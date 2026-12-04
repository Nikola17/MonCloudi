import AVFoundation
import AVKit
import SwiftUI
import UIKit

struct VideoPlayerView: View {
    let session: PlaySession
    @EnvironmentObject private var store: AppStore
    @Environment(\.dismiss) private var dismiss

    @State private var streamIndex: Int = 0
    @State private var player: AVPlayer = AVPlayer()
    @State private var showSources = false
    @State private var statusMessage: String? = nil

    private var activeStream: PlayableStream? {
        guard !session.streams.isEmpty else { return nil }
        return session.streams[min(streamIndex, session.streams.count - 1)]
    }

    var body: some View {
        ZStack(alignment: .top) {
            Color.black.ignoresSafeArea()

            NativeAVPlayerContainer(player: player)
                .ignoresSafeArea()

            // Top floating controls (Close, Title, Quality/Source Picker, External VLC/Infuse fallback)
            HStack(spacing: 12) {
                Button {
                    saveProgressAndClose()
                } label: {
                    Image(systemName: "xmark")
                        .font(.headline.weight(.bold))
                        .foregroundStyle(.white)
                        .frame(width: 38, height: 38)
                        .background(.black.opacity(0.6), in: Circle())
                }

                VStack(alignment: .leading, spacing: 2) {
                    Text(session.title)
                        .font(.headline)
                        .foregroundStyle(.white)
                        .lineLimit(1)
                    if let active = activeStream {
                        Text([session.subtitle, active.label, active.quality > 0 ? "\(active.quality)p" : nil].compactMap { $0 }.joined(separator: " · "))
                            .font(.caption)
                            .foregroundStyle(.white.opacity(0.75))
                            .lineLimit(1)
                    }
                }

                Spacer()

                if session.streams.count > 1 {
                    Button {
                        showSources = true
                    } label: {
                        Label("Sources (\(session.streams.count))", systemImage: "slider.horizontal.3")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(.black.opacity(0.65), in: Capsule())
                    }
                }

                if let active = activeStream {
                    Menu {
                        Button("Ouvrir dans VLC") { openExternal(scheme: "vlc-x-callback://x-callback-url/stream?url=", stream: active.url) }
                        Button("Ouvrir dans Infuse") { openExternal(scheme: "infuse://x-callback-url/play?url=", stream: active.url) }
                        Button("Ouvrir dans Outplayer") { openExternal(scheme: "outplayer://", stream: active.url) }
                    } label: {
                        Image(systemName: "arrow.up.forward.app")
                            .font(.headline)
                            .foregroundStyle(.white)
                            .frame(width: 38, height: 38)
                            .background(.black.opacity(0.65), in: Circle())
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 12)

            if let msg = statusMessage {
                Text(msg)
                    .font(.footnote.weight(.medium))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(.black.opacity(0.78), in: Capsule())
                    .padding(.top, 64)
            }
        }
        .onAppear {
            configureAudioSession()
            loadCurrentStream(seekResume: true)
        }
        .onDisappear {
            persistProgress()
            player.pause()
            player.replaceCurrentItem(with: nil)
        }
        .sheet(isPresented: $showSources) {
            NavigationStack {
                List {
                    ForEach(Array(session.streams.enumerated()), id: \.element.id) { idx, st in
                        Button {
                            streamIndex = idx
                            showSources = false
                            loadCurrentStream(seekResume: false)
                        } label: {
                            HStack {
                                Text(st.label).foregroundStyle(.white)
                                Spacer()
                                if st.quality > 0 {
                                    Text("\(st.quality)p")
                                        .font(.caption.weight(.bold))
                                        .foregroundStyle(Color.mcPrimarySoft)
                                }
                                if idx == streamIndex {
                                    Image(systemName: "checkmark").foregroundStyle(Color.mcPrimary)
                                }
                            }
                        }
                    }
                }
                .navigationTitle("Choisir la source")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Fermer") { showSources = false }
                    }
                }
            }
            .preferredColorScheme(.dark)
        }
    }

    private func configureAudioSession() {
        let audio = AVAudioSession.sharedInstance()
        try? audio.setCategory(.playback, mode: .moviePlayback, options: [])
        try? audio.setActive(true)
    }

    private func loadCurrentStream(seekResume: Bool) {
        guard let active = activeStream else {
            statusMessage = "Aucune source disponible"
            return
        }
        var headers = active.headers
        if headers["User-Agent"] == nil {
            headers["User-Agent"] = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
        }
        let asset = AVURLAsset(url: active.url, options: ["AVURLAssetHTTPHeaderFieldsKey": headers])
        let item = AVPlayerItem(asset: asset)
        player.replaceCurrentItem(with: item)
        if seekResume && !session.isLive && session.resumeFromSec > 10 {
            let target = CMTime(seconds: session.resumeFromSec, preferredTimescale: 600)
            player.seek(to: target)
        }
        player.play()
    }

    private func persistProgress() {
        guard !session.isLive, let item = player.currentItem else { return }
        let pos = player.currentTime().seconds
        let dur = item.duration.seconds
        if pos.isFinite && dur.isFinite && dur > 10 {
            store.updateProgress(sourceId: session.sourceId, episodeKey: session.episodeKey, positionSec: pos, durationSec: dur)
        }
    }

    private func saveProgressAndClose() {
        persistProgress()
        player.pause()
        dismiss()
    }

    private func openExternal(scheme: String, stream: URL) {
        let encoded = stream.absoluteString.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? stream.absoluteString
        if let target = URL(string: "\(scheme)\(encoded)"), UIApplication.shared.canOpenURL(target) {
            player.pause()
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
        vc.entersFullScreenWhenPlaybackBegins = false
        vc.exitsFullScreenWhenPlaybackEnds = false
        return vc
    }

    func updateUIViewController(_ uiViewController: AVPlayerViewController, context: Context) {
        if uiViewController.player !== player {
            uiViewController.player = player
        }
    }
}
