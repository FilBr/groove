#if os(macOS)
import AudioToolbox
import CoreAudio
import Foundation

/// Reads, writes, and observes the macOS default audio output device's real system volume.
final class MacSystemVolume {
    private var observedDevice: AudioObjectID = kAudioObjectUnknown
    private var onChange: ((Int?) -> Void)?
    private let queue = DispatchQueue(label: "dev.filippo.groove.system-volume")
    private var deviceListenerBlock: AudioObjectPropertyListenerBlock?
    private var volumeListenerBlock: AudioObjectPropertyListenerBlock?
    private var muteListenerBlock: AudioObjectPropertyListenerBlock?

    private static var defaultOutputAddress = AudioObjectPropertyAddress(
        mSelector: kAudioHardwarePropertyDefaultOutputDevice,
        mScope: kAudioObjectPropertyScopeGlobal,
        mElement: kAudioObjectPropertyElementMain
    )

    private static var virtualVolumeAddress = AudioObjectPropertyAddress(
        mSelector: kAudioHardwareServiceDeviceProperty_VirtualMainVolume,
        mScope: kAudioDevicePropertyScopeOutput,
        mElement: kAudioObjectPropertyElementMain
    )

    private static var muteAddress = AudioObjectPropertyAddress(
        mSelector: kAudioDevicePropertyMute,
        mScope: kAudioDevicePropertyScopeOutput,
        mElement: kAudioObjectPropertyElementMain
    )

    /// Returns true when the current default output device exposes a settable master volume.
    var isAvailable: Bool {
        guard let dev = defaultOutputDevice() else { return false }
        return isVolumeSettable(dev)
    }

    /// Current system output volume 0..100 (0 when muted), or nil if the output device has fixed volume.
    func currentPercent() -> Int? {
        guard let dev = defaultOutputDevice(), isVolumeSettable(dev) else { return nil }
        if isMuted(dev) { return 0 }
        var vol: Float32 = 0
        var size = UInt32(MemoryLayout<Float32>.size)
        var addr = Self.virtualVolumeAddress
        let status = AudioObjectGetPropertyData(dev, &addr, 0, nil, &size, &vol)
        guard status == noErr else { return nil }
        return Int((min(1, max(0, vol)) * 100).rounded())
    }

    /// Sets the macOS system output volume (0..100). Returns false if the output device doesn't support volume control.
    @discardableResult
    func setPercent(_ percent: Int) -> Bool {
        guard let dev = defaultOutputDevice(), isVolumeSettable(dev) else { return false }
        let clamped = min(100, max(0, percent))
        var vol = Float32(clamped) / 100.0
        var addr = Self.virtualVolumeAddress
        let status = AudioObjectSetPropertyData(dev, &addr, 0, nil, UInt32(MemoryLayout<Float32>.size), &vol)
        guard status == noErr else { return false }
        setMuted(dev, muted: clamped == 0)
        return true
    }

    func startObserving(onChange: @escaping (Int?) -> Void) {
        self.onChange = onChange
        let devBlock: AudioObjectPropertyListenerBlock = { [weak self] _, _ in
            guard let self else { return }
            self.reattachDeviceListeners()
            self.notifyChange()
        }
        deviceListenerBlock = devBlock
        var sysAddr = Self.defaultOutputAddress
        AudioObjectAddPropertyListenerBlock(AudioObjectID(kAudioObjectSystemObject), &sysAddr, queue, devBlock)
        reattachDeviceListeners()
    }

    func stopObserving() {
        if let devBlock = deviceListenerBlock {
            var sysAddr = Self.defaultOutputAddress
            AudioObjectRemovePropertyListenerBlock(AudioObjectID(kAudioObjectSystemObject), &sysAddr, queue, devBlock)
            deviceListenerBlock = nil
        }
        detachDeviceListeners()
        onChange = nil
    }

    deinit {
        stopObserving()
    }

    private func reattachDeviceListeners() {
        detachDeviceListeners()
        guard let dev = defaultOutputDevice() else { return }
        observedDevice = dev

        let volBlock: AudioObjectPropertyListenerBlock = { [weak self] _, _ in self?.notifyChange() }
        volumeListenerBlock = volBlock
        var volAddr = Self.virtualVolumeAddress
        if AudioObjectHasProperty(dev, &volAddr) {
            AudioObjectAddPropertyListenerBlock(dev, &volAddr, queue, volBlock)
        }

        let muteBlock: AudioObjectPropertyListenerBlock = { [weak self] _, _ in self?.notifyChange() }
        muteListenerBlock = muteBlock
        var muteAddr = Self.muteAddress
        if AudioObjectHasProperty(dev, &muteAddr) {
            AudioObjectAddPropertyListenerBlock(dev, &muteAddr, queue, muteBlock)
        }
    }

    private func detachDeviceListeners() {
        guard observedDevice != kAudioObjectUnknown else { return }
        let dev = observedDevice
        observedDevice = kAudioObjectUnknown
        if let volBlock = volumeListenerBlock {
            var volAddr = Self.virtualVolumeAddress
            AudioObjectRemovePropertyListenerBlock(dev, &volAddr, queue, volBlock)
            volumeListenerBlock = nil
        }
        if let muteBlock = muteListenerBlock {
            var muteAddr = Self.muteAddress
            AudioObjectRemovePropertyListenerBlock(dev, &muteAddr, queue, muteBlock)
            muteListenerBlock = nil
        }
    }

    private func notifyChange() {
        let value = currentPercent()
        onChange?(value)
    }

    private func defaultOutputDevice() -> AudioObjectID? {
        var dev = AudioObjectID(kAudioObjectUnknown)
        var size = UInt32(MemoryLayout<AudioObjectID>.size)
        var addr = Self.defaultOutputAddress
        let status = AudioObjectGetPropertyData(AudioObjectID(kAudioObjectSystemObject), &addr, 0, nil, &size, &dev)
        guard status == noErr, dev != kAudioObjectUnknown else { return nil }
        return dev
    }

    private func isVolumeSettable(_ dev: AudioObjectID) -> Bool {
        var addr = Self.virtualVolumeAddress
        guard AudioObjectHasProperty(dev, &addr) else { return false }
        var settable: DarwinBoolean = false
        let status = AudioObjectIsPropertySettable(dev, &addr, &settable)
        return status == noErr && settable.boolValue
    }

    private func isMuted(_ dev: AudioObjectID) -> Bool {
        var addr = Self.muteAddress
        guard AudioObjectHasProperty(dev, &addr) else { return false }
        var muted: UInt32 = 0
        var size = UInt32(MemoryLayout<UInt32>.size)
        let status = AudioObjectGetPropertyData(dev, &addr, 0, nil, &size, &muted)
        return status == noErr && muted != 0
    }

    private func setMuted(_ dev: AudioObjectID, muted: Bool) {
        var addr = Self.muteAddress
        guard AudioObjectHasProperty(dev, &addr) else { return }
        var settable: DarwinBoolean = false
        guard AudioObjectIsPropertySettable(dev, &addr, &settable) == noErr, settable.boolValue else { return }
        var value: UInt32 = muted ? 1 : 0
        AudioObjectSetPropertyData(dev, &addr, 0, nil, UInt32(MemoryLayout<UInt32>.size), &value)
    }
}
#endif
