using System.Globalization;
using System.Text.Json;

namespace Adis.AdminControll;

internal static class Ui
{
    private static readonly string Language = LanguageId(CultureInfo.CurrentUICulture);
    private static readonly Dictionary<string,string> English = Language == "de" ? [] : Load("en");
    private static readonly Dictionary<string,string> Local = Language is "de" or "en" ? [] : Load(Language);

    internal static string LanguageId(CultureInfo culture) => culture.TwoLetterISOLanguageName switch
    {
        "zh" when culture.Name is "zh-TW" or "zh-HK" or "zh-MO" || culture.Name.Contains("Hant") => "zh-hant",
        "nb" or "nn" => "no",
        "fil" => "tl",
        var code => code
    };

    private static Dictionary<string,string> Load(string code)
    {
        try
        {
            using var stream = typeof(Ui).Assembly.GetManifestResourceStream("Adis.i18n." + code + ".json");
            if (stream == null) return [];
            return JsonSerializer.Deserialize<Dictionary<string,string>>(stream) ?? [];
        }
        catch (JsonException) { return []; }
    }

    // Only UI labels go through this lookup. Commands and Docker JSON are invariant.
    internal static string T(string label)
    {
        var key = label.Trim();
        if (!English.TryGetValue(key, out var fallback)) return label;
        var translated = Local.TryGetValue(fallback, out var value) && !string.IsNullOrWhiteSpace(value) ? value : fallback;
        return label.Replace(key, translated, StringComparison.Ordinal);
    }
}
