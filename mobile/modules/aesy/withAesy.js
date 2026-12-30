const { withAndroidManifest } = require('expo/config-plugins')

module.exports = function withAesy(config) {
  return withAndroidManifest(config, (cfg) => {
    const app = cfg.modResults.manifest.application?.[0]
    if (app?.$) {
      app.$['android:allowBackup'] = 'false'
      app.$['android:dataExtractionRules'] = '@xml/data_extraction_rules'
      app.$['android:icon'] = app.$['android:roundIcon'] = '@drawable/aesy_launcher'
    }
    return cfg
  })
}
