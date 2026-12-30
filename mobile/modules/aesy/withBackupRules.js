const { withAndroidManifest } = require('expo/config-plugins')

module.exports = function withAesyBackupRules(config) {
  return withAndroidManifest(config, (cfg) => {
    const app = cfg.modResults.manifest.application?.[0]
    if (app?.$) {
      app.$['android:allowBackup'] = 'false'
      app.$['android:dataExtractionRules'] = '@xml/data_extraction_rules'
    }
    return cfg
  })
}
