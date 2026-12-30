const { withAndroidManifest } = require('expo/config-plugins')

// Los de `iconos/generar.py` y `AppIcon.kt`. El primero viene puesto. No sacar ninguno: a quien lo tenga elegido, la app
// le desaparecería del lanzador al actualizar.
const ICONS = ['colibri', 'pantallas', 'inicial', 'hilo', 'colibri_plano', 'pantallas_plano', 'inicial_plano', 'hilo_plano']
const LAUNCHER = 'android.intent.category.LAUNCHER'

module.exports = function withAesy(config) {
  return withAndroidManifest(config, (cfg) => {
    const app = cfg.modResults.manifest.application?.[0]
    if (app?.$) {
      app.$['android:allowBackup'] = 'false'
      app.$['android:dataExtractionRules'] = '@xml/data_extraction_rules'
      app.$['android:icon'] = app.$['android:roundIcon'] = `@drawable/aesy_launcher_${ICONS[0]}`
      const main = app.activity.find((a) => a.$['android:name'] === '.MainActivity')
      main['intent-filter'] = (main['intent-filter'] ?? []).filter((f) => !f.category?.some((c) => c.$['android:name'] === LAUNCHER))
      app['activity-alias'] = ICONS.map((id, i) => ({
        $: {
          'android:name': `dev.aesy.icon.${id}`,
          'android:targetActivity': '.MainActivity',
          'android:exported': 'true',
          'android:enabled': String(i === 0),
          'android:icon': `@drawable/aesy_launcher_${id}`,
          'android:roundIcon': `@drawable/aesy_launcher_${id}`,
        },
        'intent-filter': [{
          action: [{ $: { 'android:name': 'android.intent.action.MAIN' } }],
          category: [{ $: { 'android:name': LAUNCHER } }],
        }],
      }))
    }
    return cfg
  })
}
