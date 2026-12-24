using NAudio.MediaFoundation;
using NAudio.Wave;
using System.Runtime.InteropServices;
using static NAudio.MediaFoundation.MediaFoundationAttributes;
using static NAudio.MediaFoundation.MediaFoundationApi;
using static System.Runtime.InteropServices.Marshal;

namespace CozyTing;

// The Microsoft encoder emits one raw AAC-LC access unit per 1024 stereo frames.
internal sealed class Aac : IDisposable
{
    public const int Rate = 48000, Frames = 1024, Samples = Frames * 2;
    readonly IMFTransform transform;
    readonly int capacity;
    long frame;
    readonly MFT_OUTPUT_DATA_BUFFER[] results = new MFT_OUTPUT_DATA_BUFFER[1];
    readonly byte[] encoded;
    public Aac()
    {
        var type = Type.GetTypeFromCLSID(new Guid("93AF0C51-2275-45D2-A35B-F2BA21CAED00"), true)!;
        transform = (IMFTransform)Activator.CreateInstance(type)!;
        var pcm = CreateMediaTypeFromWaveFormat(new WaveFormat(Rate, 16, 2));
        var aac = CreateMediaType();
        try {
            aac.SetGUID(MF_MT_MAJOR_TYPE, MediaTypes.MFMediaType_Audio);
            aac.SetGUID(MF_MT_SUBTYPE, AudioSubtypes.MFAudioFormat_AAC);
            aac.SetUINT32(MF_MT_AUDIO_SAMPLES_PER_SECOND, Rate);
            aac.SetUINT32(MF_MT_AUDIO_NUM_CHANNELS, 2);
            aac.SetUINT32(MF_MT_AUDIO_BITS_PER_SAMPLE, 16);
            aac.SetUINT32(MF_MT_AUDIO_AVG_BYTES_PER_SECOND, 24000);
            aac.SetUINT32(MF_MT_AAC_PAYLOAD_TYPE, 0);
            transform.SetInputType(0, pcm, 0);
            transform.SetOutputType(0, aac, 0);
            transform.GetOutputStreamInfo(0, out var info);
            capacity = Math.Max(info.cbSize, 8192);
            encoded = new byte[capacity];
            transform.ProcessMessage(MFT_MESSAGE_TYPE.MFT_MESSAGE_NOTIFY_BEGIN_STREAMING, 0);
            transform.ProcessMessage(MFT_MESSAGE_TYPE.MFT_MESSAGE_NOTIFY_START_OF_STREAM, 0);
        } catch { ReleaseComObject(transform); throw; }
        finally { ReleaseComObject(pcm); ReleaseComObject(aac); }
    }

    static IMFSample Allocate(int bytes, short[]? input = null)
    {
        var sample = CreateSample();
        var buf = CreateMemoryBuffer(bytes);
        try {
            if (input != null) {
                buf.Lock(out var p, out _, out _);
                try { Copy(input, 0, p, input.Length); }
                finally { buf.Unlock(); }
                buf.SetCurrentLength(bytes);
            }
            sample.AddBuffer(buf);
            return sample;
        } catch { ReleaseComObject(sample); throw; }
        finally { ReleaseComObject(buf); }
    }

    public void Encode(short[] pcm, Action<byte[],int> send)
    {
        if (pcm.Length != Samples) throw new ArgumentException(Words.Get("PcmSize"));
        var input = Allocate(pcm.Length * 2, pcm);
        try {
            long t = frame * 10_000_000 / Rate;
            frame += Frames;
            input.SetSampleTime(t);
            input.SetSampleDuration(frame * 10_000_000 / Rate - t);
            transform.ProcessInput(0, input, 0);
        } finally { ReleaseComObject(input); }
        while (true) {
            var output = Allocate(capacity);
            results[0] = new() { pSample = output };
            try {
                var hr = transform.ProcessOutput(0, 1, results, out _);
                if (hr == unchecked((int)0xc00d6d72)) return;
                ThrowExceptionForHR(hr);
                output.ConvertToContiguousBuffer(out var data);
                try {
                    data.Lock(out var start, out _, out int len);
                    try { Copy(start, encoded, 0, len); }
                    finally { data.Unlock(); }
                    if (len > 0) send(encoded, len);
                } finally { ReleaseComObject(data); }
            } finally {
                if (results[0].pEvents != null) ReleaseComObject(results[0].pEvents);
                ReleaseComObject(output);
                results[0] = default;
            }
        }
    }
    public void Dispose() => ReleaseComObject(transform);
}
