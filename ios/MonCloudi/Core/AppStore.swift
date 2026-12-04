import Foundation
import SwiftUI

@MainActor
final class AppStore: ObservableObject {
    @Published var settings: AppSettings = AppSettings()
    @Published var library: LibraryData = LibraryData()
    @Published var toastMessage: String? = nil

    private let rootDir: URL
    private let encoder: JSONEncoder = {
        let e = JSONEncoder()
        e.outputFormatting = [.prettyPrinted, .sortedKeys]
        return e
    }()
    private let decoder = JSONDecoder()

    init() {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        rootDir = base.appendingPathComponent("MonCloudi", isDirectory: true)
        try? FileManager.default.createDirectory(at: rootDir, withIntermediateDirectories: true)
        loadAll()
    }

    var currentProfile: Profile {
        settings.profiles.first(where: { $0.id == settings.currentProfile })
            ?? settings.profiles.first
            ?? Profile()
    }

    var appVersion: String {
        (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String) ?? "3.6.0"
    }

    private var settingsFile: URL { rootDir.appendingPathComponent("settings.json") }

    private func libraryFile(for profileId: String) -> URL {
        if profileId == "default" {
            return rootDir.appendingPathComponent("library.json")
        }
        let safe = profileId.replacingOccurrences(of: "[^A-Za-z0-9._-]", with: "_", options: .regularExpression)
        return rootDir.appendingPathComponent("library-\(safe).json")
    }

    private func loadAll() {
        if let data = try? Data(contentsOf: settingsFile),
           let decoded = try? decoder.decode(AppSettings.self, from: data) {
            settings = decoded
        }
        if settings.profiles.isEmpty {
            settings.profiles = [Profile()]
            settings.currentProfile = "default"
        }
        loadLibrary(for: currentProfile.id)
    }

    private func loadLibrary(for profileId: String) {
        let file = libraryFile(for: profileId)
        if let data = try? Data(contentsOf: file),
           let decoded = try? decoder.decode(LibraryData.self, from: data) {
            library = decoded
        } else {
            library = LibraryData()
        }
    }

    func updateSettings(_ mutate: (inout AppSettings) -> Void) {
        var copy = settings
        mutate(&copy)
        settings = copy
        if let data = try? encoder.encode(copy) {
            try? data.write(to: settingsFile, options: .atomic)
        }
    }

    private func saveLibrary() {
        let file = libraryFile(for: currentProfile.id)
        if let data = try? encoder.encode(library) {
            try? data.write(to: file, options: .atomic)
        }
    }

    func switchProfile(to id: String) {
        guard settings.profiles.contains(where: { $0.id == id }) else { return }
        updateSettings { $0.currentProfile = id }
        loadLibrary(for: id)
    }

    func saveProfile(_ profile: Profile) {
        updateSettings { s in
            if let idx = s.profiles.firstIndex(where: { $0.id == profile.id }) {
                s.profiles[idx] = profile
            } else {
                s.profiles.append(profile)
            }
        }
    }

    func deleteProfile(id: String) {
        guard settings.profiles.count > 1 else { return }
        let remaining = settings.profiles.filter { $0.id != id }
        let nextCurrent = settings.currentProfile == id ? (remaining.first?.id ?? "default") : settings.currentProfile
        updateSettings {
            $0.profiles = remaining
            $0.currentProfile = nextCurrent
        }
        try? FileManager.default.removeItem(at: libraryFile(for: id))
        loadLibrary(for: nextCurrent)
    }

    func isFavorite(_ item: SavedItem) -> Bool {
        library.favorites.contains(where: { $0.id == item.id })
    }

    func toggleFavorite(_ item: SavedItem) {
        if isFavorite(item) {
            library.favorites.removeAll(where: { $0.id == item.id })
            showToast("Retiré de Ma liste")
        } else {
            library.favorites.insert(item, at: 0)
            showToast("Ajouté à Ma liste")
        }
        saveLibrary()
    }

    func recordHistory(item: SavedItem, episodeLabel: String? = nil, episodeKey: String? = nil) {
        library.history.removeAll(where: { $0.item.id == item.id })
        library.history.insert(HistoryEntry(item: item, episodeLabel: episodeLabel, episodeKey: episodeKey), at: 0)
        if library.history.count > 80 {
            library.history = Array(library.history.prefix(80))
        }
        saveLibrary()
    }

    func progressKey(sourceId: String, episodeKey: String) -> String {
        "\(sourceId)|\(episodeKey)"
    }

    func progress(sourceId: String, episodeKey: String) -> WatchProgress? {
        library.progress[progressKey(sourceId: sourceId, episodeKey: episodeKey)]
    }

    func updateProgress(sourceId: String, episodeKey: String, positionSec: Double, durationSec: Double) {
        guard durationSec > 10 else { return }
        library.progress[progressKey(sourceId: sourceId, episodeKey: episodeKey)] = WatchProgress(
            positionSec: max(0, positionSec),
            durationSec: durationSec
        )
        saveLibrary()
    }

    func showToast(_ message: String) {
        toastMessage = message
        Task {
            try? await Task.sleep(nanoseconds: 2_800_000_000)
            if toastMessage == message {
                toastMessage = nil
            }
        }
    }
}
