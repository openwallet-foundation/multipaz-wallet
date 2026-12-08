import SwiftUI
import Foundation

@Observable
class SettingsModel {
    private static func makeUserDefaults() -> UserDefaults {
        if let appGroupId = Bundle.main.object(forInfoDictionaryKey: "AppGroupID") as? String,
           !appGroupId.isEmpty,
           let sharedDefaults = UserDefaults(suiteName: appGroupId) {
            return sharedDefaults
        }
        return UserDefaults.standard
    }

    private let defaults: UserDefaults
    
    // MARK: - Published Properties
    
    var explicitlySignedOut: Bool {
        didSet {
            defaults.set(explicitlySignedOut, forKey: "explicitlySignedOut")
        }
    }
    
    var devMode: Bool {
        didSet {
            defaults.set(devMode, forKey: "devMode")
        }
    }
    
    var provisioningServerUrl: String {
        didSet {
            defaults.set(provisioningServerUrl, forKey: "provisioningServerUrl")
        }
    }
    
    var presentmentFaceMatcher: String {
        didSet {
            defaults.set(presentmentFaceMatcher, forKey: "presentmentFaceMatcher")
        }
    }
    
    // MARK: - Initialization
    
    init() {
        let defaults = Self.makeUserDefaults()
        self.defaults = defaults
        if defaults !== UserDefaults.standard {
            for key in ["explicitlySignedOut", "devMode", "provisioningServerUrl", "presentmentFaceMatcher"] {
                if defaults.object(forKey: key) == nil,
                   let legacyValue = UserDefaults.standard.object(forKey: key) {
                    defaults.set(legacyValue, forKey: key)
                }
            }
        }
        // UserDefaults synchronously loads data, so no async factory method is needed.
        self.explicitlySignedOut = defaults.bool(forKey: "explicitlySignedOut")
        self.devMode = defaults.bool(forKey: "devMode")
        self.provisioningServerUrl = defaults.string(forKey: "provisioningServerUrl") ?? "https://issuer.multipaz.org/issuer"
        self.presentmentFaceMatcher = defaults.string(forKey: "presentmentFaceMatcher") ?? "MobileFaceNet"
    }
    
    // MARK: - Methods
    
    func resetSettings() {
        explicitlySignedOut = false
        devMode = false
        provisioningServerUrl = "https://issuer.multipaz.org/issuer"
        presentmentFaceMatcher = "MobileFaceNet"
    }
    
}
