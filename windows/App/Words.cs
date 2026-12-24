using System.Globalization;
using System.Resources;

namespace CozyTing;

internal static class Words
{
    static readonly ResourceManager Resources = new("CozyTing.Words", typeof(Words).Assembly);
    static readonly CultureInfo En = CultureInfo.GetCultureInfo("en");
    static readonly CultureInfo Zh = CultureInfo.GetCultureInfo("zh-CN");
    static volatile CultureInfo language = Zh;
    // Windows display language is per user and can differ from the OS install language.
    internal static bool UseEnglish(string? id,CultureInfo system)
    {
        if(id=="zh-CN")return false;
        if(id=="en")return true;
        for(var c=system; c.Name.Length>0; c=c.Parent){
            if(c.Name is "zh-Hans" or "zh-CHS" or "zh-CN" or "zh-SG" or "zh-MY")return false;
            if(c.Name is "zh-Hant" or "zh-CHT" or "zh-TW" or "zh-HK" or "zh-MO")return true;
        }
        return true;
    }
    public static bool English => language == En;
    public static void Select(string? id)
    {
        language = UseEnglish(id,CultureInfo.CurrentUICulture) ? En : Zh;
    }
    public static string Get(string key) =>
        Resources.GetString(key,language) ?? throw new MissingManifestResourceException(key);
    public static string Get(string key, params object[] args) =>
        string.Format(language,Get(key),args);

    // Keep controls, bindings and the active audio session alive. Only map complete
    // static resource values. The caller re-renders dynamic labels from live data.
    public static Func<string,string> Switch(string id)
    {
        var previous = language;
        Select(id);
        var entries = Resources.GetResourceSet(previous,true,true)!;
        var map = new Dictionary<string,string>(StringComparer.Ordinal);
        foreach (System.Collections.DictionaryEntry entry in entries) {
            if (entry.Value is string value && !value.Contains('{'))
                map.TryAdd(value,Get((string)entry.Key));
        }
        return text => map.GetValueOrDefault(text,text);
    }

    public static void Refresh(Control root, Func<string,string> translate, ToolTip? tips=null,
        Control? skip=null)
    {
        if(root==skip)return; // Device names and editable fields belong to the user.
        if(root is Label or ButtonBase or Form) root.Text=translate(root.Text);
        if(root.AccessibleName is string name)root.AccessibleName=translate(name);
        if(tips?.GetToolTip(root) is {Length:>0} old)tips.SetToolTip(root,translate(old));
        foreach(Control child in root.Controls)Refresh(child,translate,tips,skip);
    }

    public static void RefreshChoices(ComboBox options, Func<string,string> translate)
    {
        options.BeginUpdate();
        try {
            for(int i=0;i<options.Items.Count;i++)
                if(options.Items[i] is string item)options.Items[i]=translate(item);
        } finally { options.EndUpdate(); }
    }
}
