using Windows.Devices.Bluetooth;
using Windows.Devices.Enumeration;
using Windows.Media.Audio;

namespace CozyTing;

// The OS handles pairing, codecs and playback. No PCM or pairing keys here.
internal sealed class BluetoothReceiver : IDisposable
{
    AudioPlaybackConnection? connection;
    public bool Open { get { try{return connection?.State==AudioPlaybackConnectionState.Opened;}catch{return false;} } }
    public string Radio { get; private set; } = "";
    public string LastError { get; private set; } = "";
    public sealed record Source(string Id, string Name, Guid Container=default) {
        public override string ToString() => Name;
    }
    public static Source? Choose(IEnumerable<Source> available,string selected,string model,string alias) {
        var all=available.ToArray();
        var matches=all.Where(d=>selected.Length!=0 ? selected==d.Id :
            (model.Length>0 && d.Name.Equals(model,StringComparison.OrdinalIgnoreCase)) ||
            (alias.Length>0 && d.Name.Equals(alias,StringComparison.OrdinalIgnoreCase))).ToArray();
        return matches.Length==1?matches[0]:null;
    }

    public async Task RefreshRadio() {
        try {
            var adapter = await BluetoothAdapter.GetDefaultAsync();
            var address=adapter?.BluetoothAddress??0;
            Radio=address==0?"":string.Join(":",Enumerable.Range(0,6).Select(i=>((address>>(8*(5-i)))&255).ToString("X2")));
        } catch {Radio="";}
    }
    public async Task<Source[]> Sources() {
        try {
            var found=await DeviceInformation.FindAllAsync(AudioPlaybackConnection.GetDeviceSelector(),[BluetoothInput.ContainerKey]);
            return found.Where(d=>d.IsEnabled).Select(d=>new Source(d.Id,d.Name,BluetoothInput.ContainerId(d))).ToArray();
        } catch {return [];}
    }

    public async Task<bool> Start(Source source, CancellationToken token) {
        Dispose();
        LastError="";
        AudioPlaybackConnection? next=null;
        try {
            token.ThrowIfCancellationRequested();
            next=AudioPlaybackConnection.TryCreateFromId(source.Id);
            if(next==null) {LastError="missing";return false;}
            await next.StartAsync().AsTask(token);
            var result=await next.OpenAsync().AsTask(token);
            if(result.Status!=AudioPlaybackConnectionOpenResultStatus.Success) {
                LastError=result.Status.ToString();return false;
            }
            // Success can be reported while the underlying A2DP profile is still connecting.
            for(int i=0;i<60 && next.State!=AudioPlaybackConnectionState.Opened;i++)
                await Task.Delay(150,token);
            token.ThrowIfCancellationRequested();
            if(next.State!=AudioPlaybackConnectionState.Opened){LastError="timeout";return false;}
            connection=next;next=null;
            return true;
        } catch(OperationCanceledException){ LastError="cancelled";return false; }
        catch(Exception e){ LastError=e.GetType().Name;return false; }
        finally{next?.Dispose();}
    }
    public void Dispose() {
        var previous=connection;
        connection=null;
        try {previous?.Dispose();}catch {}
    }
}
