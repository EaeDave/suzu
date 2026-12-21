pragma Singleton
import QtQuick
import qs.Commons
import qs.Commons as Commons

// Suzu's language. choice "" follows Omarchy's; a code from `choices` pins
// Suzu alone to it, whatever the rest of the desktop speaks. It covers
// Suzu's own strings (i18n/<code>.json over en.json, like
// Commons.Translations), the strings the cloned clock reads from Omarchy's
// catalogs (shell()), and how dates and numbers are written. The panel loads
// and saves the choice (prefs "language", this computer only).
QtObject {
  id: root

  // The codes the settings offer, each with its name in its own language.
  readonly property var choices: [
    { value: "", label: "Auto" },
    { value: "en", label: "English" },
    { value: "pt-BR", label: "Português" }
  ]
  property string choice: ""
  readonly property bool pinned: choices.some(function(c) { return c.value !== "" && c.value === root.choice })

  readonly property string language: pinned ? choice : Commons.I18n.language
  readonly property string baseLanguage: language.split("-")[0]
  readonly property var locale: pinned ? (Commons.I18n.parseCatalog(Commons.I18n.registryFile.text)[language] || ({})) : ({})
  readonly property string formatLocale: pinned ? (locale.formatLocale || "en-US") : Commons.I18n.formatLocale
  readonly property bool rightToLeft: pinned ? locale.direction === "rtl" : Commons.I18n.rightToLeft

  // Suzu's strings: English, then the base language, then the language.
  readonly property string directory: String(Qt.resolvedUrl(".")).replace(/^file:\/\//, "").replace(/\/+$/, "")
  readonly property var strings: {
    var merged = ({})
    var layers = [parse(englishFile.text), parse(baseFile.text), parse(languageFile.text)]
    for (var i = 0; i < layers.length; i++)
      for (var key in layers[i])
        if (typeof layers[i][key] === "string") merged[key] = layers[i][key]
    return merged
  }

  // The pinned language's Omarchy catalog, for shell().
  readonly property var shellStrings: pinned ? parse(shellFile.text) : ({})

  function t(key, fallback) {
    var value = root.strings[key]
    if (typeof value === "string" && value.length > 0) return value
    return fallback !== undefined ? fallback : key
  }

  // An Omarchy string (clock.*), in Suzu's language.
  function shell(key, fallback) {
    if (!root.pinned) return Commons.I18n.t(key, fallback)
    var value = root.shellStrings[key]
    if (value && typeof value === "object") value = value.other
    if (typeof value === "string" && value.length > 0) return value
    value = Commons.I18n.englishStrings[key]
    if (value && typeof value === "object") value = value.other
    if (typeof value === "string" && value.length > 0) return value
    return fallback !== undefined ? fallback : key
  }

  // Like Commons.I18n.formatNumber; the pinned languages write Latin digits.
  function formatNumber(value, decimals) {
    if (!root.pinned) return Commons.I18n.formatNumber(value, decimals)
    var text = decimals === undefined ? String(value) : Number(value).toFixed(decimals)
    return text.replace(".", root.locale.decimal || ".")
  }

  function parse(raw) {
    try {
      var parsed = JSON.parse(raw || "{}")
      return (parsed && typeof parsed === "object" && !Array.isArray(parsed)) ? parsed : ({})
    } catch (e) {
      return ({})
    }
  }

  property Commons.WatchedFile englishFile: Commons.WatchedFile { path: root.directory + "/en.json" }
  property Commons.WatchedFile baseFile: Commons.WatchedFile {
    path: root.baseLanguage !== root.language && root.baseLanguage !== "en" ? root.directory + "/" + root.baseLanguage + ".json" : ""
  }
  property Commons.WatchedFile languageFile: Commons.WatchedFile {
    path: root.language !== "en" ? root.directory + "/" + root.language + ".json" : ""
  }
  property Commons.WatchedFile shellFile: Commons.WatchedFile {
    path: root.pinned ? Commons.I18n.omarchyPath + "/default/i18n/" + root.language + "/shell.json" : ""
  }
}
