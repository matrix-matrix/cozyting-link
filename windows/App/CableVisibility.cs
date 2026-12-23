using Microsoft.Win32;
using NAudio.CoreAudioApi;

namespace CozyTing;

internal sealed record CablePort(string Id, string Driver, string Description, DataFlow Flow, DeviceState State)
{
    public bool IsCable16 => Flow == DataFlow.Render && !string.IsNullOrWhiteSpace(Id)
        && string.Equals(Driver, "VB-Audio Virtual Cable", StringComparison.OrdinalIgnoreCase)
        && string.Equals(Description, "CABLE In 16ch", StringComparison.OrdinalIgnoreCase)
        && State is DeviceState.Active or DeviceState.Disabled;
}

// Only write a restore marker for an enabled port changed by this installer.
// Keeping it on a second install is what preserves the original state.
internal static class CableVisibility
{
    public static bool Apply(bool hide, string? owned, IEnumerable<CablePort> ports,
        Action<string?> remember, Func<string,bool,bool> setVisible)
    {
        if (!hide && owned == null) return true;
        var targets = ports.Where(port => port.IsCable16 && (owned == null ||
            port.Id.Equals(owned, StringComparison.OrdinalIgnoreCase))).ToArray();
        if (targets.Length == 0) return owned == null;
        if (targets.Length != 1) return false;
        var target = targets[0];
        if (hide) {
            if (target.State == DeviceState.Disabled) return true;
            // Save before changing the endpoint so interrupted installs can undo it.
            if (owned == null) remember(target.Id);
            return setVisible(target.Id, false);
        }
        if (target.State != DeviceState.Active && !setVisible(target.Id, true)) return false;
        remember(null);
        return true;
    }
}

internal static partial class Devices
{
    const string HiddenCable16 = "HiddenCable16Endpoint";

    static CablePort ReadCablePort(MMDevice device) => new(device.ID, device.DeviceFriendlyName,
        device.Properties[PropertyKeys.PKEY_Device_DeviceDesc].Value as string ?? "",
        device.DataFlow, device.State);

    static bool ChangeCable16(string id, bool visible)
    {
        using var enumerator = new MMDeviceEnumerator();
        using (var device = enumerator.GetDevice(id)) {
            var port = ReadCablePort(device);
            if (!port.IsCable16) return false;
            if ((port.State == DeviceState.Active) == visible) return true;
        }

        WithPolicy(cfg => cfg.SetEndpointVisibility(id, visible));
        var expected = visible ? DeviceState.Active : DeviceState.Disabled;
        for (int i = 0; i < 24; i++) {
            using var check = enumerator.GetDevice(id);
            if (check.State == expected) return true;
            Thread.Sleep(80);
        }
        return false;
    }

    internal static List<CablePort> CablePorts()
    {
        using var enumerator = new MMDeviceEnumerator();
        var ports = new List<CablePort>();
        var devices = enumerator.EnumerateAudioEndPoints(DataFlow.Render, DeviceState.Active | DeviceState.Disabled);
        foreach (var device in devices) {
            using (device) {
                try { ports.Add(ReadCablePort(device)); }
                catch (System.Runtime.InteropServices.COMException) { /* Device disappeared during enumeration. */ }
            }
        }
        return ports;
    }

    public static bool ConfigureCable16(bool hide)
    {
        using var registry = Registry.CurrentUser.CreateSubKey(Key);
        string? owned = registry.GetValue(HiddenCable16) as string;
        if (!hide && owned == null) return true;
        return CableVisibility.Apply(hide, owned, CablePorts(), id => {
            if (id == null) registry.DeleteValue(HiddenCable16, false);
            else registry.SetValue(HiddenCable16, id, RegistryValueKind.String);
            registry.Flush();
        }, ChangeCable16);
    }
}
