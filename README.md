# Radio (ébauche)

Appli Android : webradio, FM et AM via une clé RTL-SDR, DAB+ à venir.

## Ce qui marche

- **Webradio** : recherche dans l'annuaire [radio-browser.info](https://www.radio-browser.info), lecture en arrière-plan (Media3, notification, écran verrouillé), titre en cours (ICY).
- **FM** (87,5–108 MHz, mono) et **AM** (ondes moyennes au pas de 9 kHz, ondes courtes jusqu'à 30 MHz) : démodulation en Kotlin (`dsp/`) du flux I/Q d'un serveur `rtl_tcp`, testée par `DspTest`.
- **DAB+** : table des canaux de la bande III et interface `DabDecoder`, sans décodeur.

## Sources I/Q

1. **Clé USB sur le téléphone** : l'appli « RTL-SDR driver » (`marto.rtl_tcp_andro`) ouvre la clé et sert `rtl_tcp` sur `127.0.0.1:14423`. Son support du tuner R828S de la RTL-SDR Blog V4L n'est pas vérifié.
2. **Serveur réseau** : sur un PC avec les pilotes RTL-SDR Blog (qui gèrent la V4L) :
   `rtl_tcp -a 0.0.0.0 -p 1234 -s 1152000`, puis l'adresse du PC dans l'appli.

La clé est accordée 288 kHz (fs/4) au-dessus de la station pour éviter le pic DC ; `convertShiftQuarter` ramène la station à 0 Hz.

## Construire

```
set JAVA_HOME=C:\Program Files\Android\Android Studio\jbr
gradlew assembleDebug testDebugUnitTest
```

## À faire

- DAB+ : cœur de welle.io ou dablin (GPL) compilé avec le NDK, nourri du même flux I/Q.
- FM stéréo et RDS (à partir de la sortie du discriminateur à 288 kHz).
- Service au premier plan pour la FM/AM écran éteint ; rééchantillonnage contre la dérive d'horloge clé/audio.
- Pilote USB intégré (libusb + librtlsdr RTL-SDR Blog en NDK) pour se passer de l'appli driver.
- Favoris, bascule automatique FM/DAB+ ↔ webradio de la même station.
