using static CozyTing.Theme;

namespace CozyTing;

internal sealed partial class MainForm
{
    Form? bluetoothWindow;
    internal void ShowBluetooth() {
        if(bluetoothWindow is {IsDisposed:false}){bluetoothWindow.Activate();return;}
        using var view=new Form {Text=Words.Get("BtOptions"),FormBorderStyle=FormBorderStyle.FixedDialog,
            StartPosition=FormStartPosition.CenterParent,MaximizeBox=false,MinimizeBox=false,
            AutoScaleDimensions=new SizeF(96,96),AutoScaleMode=AutoScaleMode.Dpi,
            BackColor=White,Font=Face(),ClientSize=new Size(546,518),ShowInTaskbar=false,Icon=Icon};
        bluetoothWindow=view;
        Label Caption(string text,int y,int height,bool bold=false) {
            var v=new Label {Text=text,Font=Face(bold?11f:9.5f,bold),ForeColor=bold?Primary:Secondary,
                UseMnemonic=false,TextAlign=ContentAlignment.MiddleLeft,AutoEllipsis=true};
            v.SetBounds(23,y,500,height);view.Controls.Add(v);return v;
        }
        ActionButton Btn(string text,int x,int top,int width,Action onClick) {
            var v=new ActionButton{Text=text,Font=Face(9.4f,true)};
            v.SetBounds(x,top,width,37);v.Style(Soft,Blue,Soft);
            v.Click+=(_,_)=>onClick();view.Controls.Add(v);return v;
        }
        var status=Caption(BtStatus,11,36,true);
        Caption(Words.Get("BtExplain"),46,82);
        var device=new ComboBox{DropDownStyle=ComboBoxStyle.DropDownList,AccessibleName=Words.Get("BtSources"),Font=Face(10f)};
        device.SetBounds(23,256,352,32);view.Controls.Add(device);
        async void RefreshSources(){
            if(view.IsDisposed)return;
            device.Items.Clear();
            var items=await bt.Sources();
            if(view.IsDisposed)return;
            device.Items.AddRange(items);
            var current=BluetoothReceiver.Choose(items,config.Link.BtDevice,link.Name,Phone.Text("btName"));
            device.SelectedIndex=current==null?-1:Array.IndexOf(items,current);
            device.Enabled=items.Length>0 && !BtLive;
            status.Text=items.Length==0?Words.Get("BtNoSource"):BtStatus;
        }
        device.SelectionChangeCommitted+=(_,_)=>{
            if(!BtLive && link.Online && device.SelectedItem is BluetoothReceiver.Source selected &&
                MessageBox.Show(view, Words.Get("BtBinding",selected.Name,link.Name),Words.Get("BtSources"),
                        MessageBoxButtons.OKCancel,MessageBoxIcon.Question)==DialogResult.OK){
                config.Link.BtDevice=selected.Id;config.Save();btIssue="";
            } else RefreshSources();
        };
        void Request(bool bluetooth){
            if(!link.Online || !config.Link.Control || !Phone.Yes("btFeature")){status.Text=BtStatus;return;}
            if(bluetooth && !BtBound){
                status.Text=Words.Get("BtNeedPair");
                link.Send(new{op="btGuide"});return;
            }
            if(bluetooth && !BtPermitted){status.Text=Words.Get("BothNeedsMix");return;}
            if(link.Send(new{op="btSelect",on=bluetooth})){btIssue="";view.Close();}
        }
        if(BtLive) Btn(Words.Get("BtReturn"),23,132,500,()=>Request(false));
        else if(!BtBound) Btn(Words.Get("BtSetupPhone"),23,132,500,()=>Request(true));
        else if(Phone.Yes("relay")) Btn(Words.Get("BtToBlue"),23,132,500,()=>Request(true));
        else Caption(Words.Get("BtReadyInfo"),132,40,true);
        Caption(Words.Get("BtSources"),177,33,true);
        Caption(Words.Get("BtChooseHelp"),207,42);
        var refresh=Btn(Words.Get("BtRefresh"),388,252,135,RefreshSources);
        CenterRow(refresh,device);
        Caption(Words.Get("BtHow"),296,144);
        Btn(Words.Get("BtSettings"),23,461,250,()=>{
            try { System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo("ms-settings:bluetooth"){UseShellExecute=true}); }
            catch {status.Text=Words.Get("BtNeedPair");}
        });
        Btn(Words.Get("BtClose"),376,461,147,()=>view.Close());
        view.KeyPreview=true;
        view.KeyDown+=(_,e)=>{if(e.KeyCode==Keys.Escape && !device.DroppedDown)view.Close();};
        view.Shown+=(_,_)=>RefreshSources();
        view.FormClosed+=(_,_)=>bluetoothWindow=null;
        view.ShowDialog(this);
    }
}
