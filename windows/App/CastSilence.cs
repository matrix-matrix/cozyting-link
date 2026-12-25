using System.Drawing.Drawing2D;
using static CozyTing.Theme;

namespace CozyTing;

// Lifetime is the audio stream, not the phone connection. A delayed unmute
// must never apply to another stream, even after reconnect or process restart.
internal sealed class CastSilence
{
    public string Id {get;} = Guid.NewGuid().ToString("N");
    volatile bool muted;
    public bool Muted => muted;
    public bool Handle(System.Text.Json.Nodes.JsonObject message)
        => message.Text("op")=="castMute" &&
           message["on"] is System.Text.Json.Nodes.JsonValue value &&
           value.TryGetValue<bool>(out var on) && Set(message.Text("muteSession"),on);

    public bool Set(string session,bool value)
    {
        if(session!=Id)return false;
        muted=value;
        return true;
    }
}

internal sealed partial class MainForm
{
    bool PhoneCanMute => session==null && link.Online && config.Link.Control &&
        Phone.Yes("direct") && Phone.Yes("control") && Phone.Text("muteSession").Length>0;

    void MirrorCastMute()
    {
        try { systemVolume?.MirrorMute(); }
        catch { VolumeLinkFailed(); }
        UpdateVolumeLabel();
        ShowCastMute();
    }

    void ChangeCastMute()
    {
        if(busy || closing || testing)return;
        if(session is { } stream){
            try { systemVolume?.ReadMute(); }
            catch { VolumeLinkFailed(); }
            stream.Silence.Set(stream.Silence.Id,!stream.Silence.Muted);
            MirrorCastMute();
            Share();
            return;
        } else if(PhoneCanMute){
            bool next=!Phone.Yes("castMuted");
            if(link.Send(new{op="castMute",muteSession=Phone.Text("muteSession"),on=next}))
                Phone!["castMuted"]=next;
        }
        ShowCastMute();
    }

    void ShowCastMute()
    {
        bool remote=PhoneCanMute;
        bool enabled=!busy && !testing && !closing && (session!=null || remote);
        bool muted=session?.Silence.Muted??(remote && Phone.Yes("castMuted"));
        var label=Words.Get(!enabled?"MuteHint":muted?"Unmute":"Mute");
        if(speakerToggle.AccessibleName!=label){
            speakerToggle.AccessibleName=label;
            tips.SetToolTip(speakerToggle,label);
        }
        speakerToggle.Enabled=enabled;
        speakerToggle.ShowMute(muted);
    }
}

internal sealed class SpeakerToggle : Button
{
    bool muted,hover;
    public SpeakerToggle()
    {
        Name="SpeakerMute";
        Enabled=false;
        FlatStyle=FlatStyle.Flat;
        FlatAppearance.BorderSize=0;
        Cursor=Cursors.Hand;
        SetStyle(ControlStyles.UserPaint | ControlStyles.ResizeRedraw | ControlStyles.OptimizedDoubleBuffer,true);
    }
    public void ShowMute(bool on)
    {
        if(on==muted)return;
        muted=on;
        Invalidate();
    }
    protected override void OnMouseEnter(EventArgs e){base.OnMouseEnter(e);hover=true;Invalidate();}
    protected override void OnMouseLeave(EventArgs e){base.OnMouseLeave(e);hover=false;Invalidate();}
    protected override void OnPaint(PaintEventArgs e)
    {
        var g=e.Graphics;
        g.Clear(Parent?.BackColor??White);
        var accent=!Enabled?Theme.Muted:muted?Danger:Blue;
        var bg=muted?Color.FromArgb(255,236,234):hover && Enabled?Soft:White;
        Box(this,g,bg,Focused && ShowFocusCues?accent:bg,8);
        g.ScaleTransform(Width/36f,Height/36f);
        using var brush=new SolidBrush(accent);
        using var pen=new Pen(accent,1.9f) {StartCap=LineCap.Round,EndCap=LineCap.Round};
        g.FillPolygon(brush,new Point[]{new(7,15),new(11,15),new(17,10),new(17,26),new(11,21),new(7,21)});
        if(muted){
            g.DrawLine(pen,21,15,27,21);
            g.DrawLine(pen,21,21,27,15);
        } else {
            g.DrawArc(pen,13,12,10,12,-47,94);
            g.DrawArc(pen,9,8,19,20,-50,100);
        }
    }
}
