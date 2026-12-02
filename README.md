# Radio

Appli Android (7.0 et plus, interface Material 3 Expressive) : webradio, et FM / AM / DAB+ via une clé RTL-SDR.

## Sources

- **Webradio** : annuaire [radio-browser.info](https://www.radio-browser.info), lecture en arrière-plan (Media3), titre en cours.
- **FM** (87,5–108 MHz) : stéréo (boucle sur le pilote 19 kHz), désaccentuation 50 µs, recherche automatique ⏮ ⏭.
- **AM** : ondes moyennes au pas de 9 kHz, ondes courtes jusqu'à 30 MHz, largeur de bande 3 / 5 / 8 kHz.
- **DAB+** : décodeur complet en Kotlin (`dab/`) — synchro OFDM mode I, DQPSK, Viterbi, FIC (noms d'ensemble et de stations), désentrelacement temporel, EEP, superframes (firecode, Reed-Solomon), audio HE-AAC v1/v2 ou AAC-LC par le décodeur d'Android. Recherche sur les 41 canaux de la bande III.

Pour toutes : favoris, minuteur de veille, écoute écran éteint (service au premier plan), gain auto ou manuel, Bias-T.

## Clé RTL-SDR

1. **Sur le téléphone** : l'appli « RTL-SDR driver » (`marto.rtl_tcp_andro`) ouvre la clé et sert `rtl_tcp` sur `127.0.0.1:14423`. Son support du tuner R828S de la V4L n'est pas vérifié.
2. **Sur un PC** du réseau, avec les pilotes RTL-SDR Blog : `rtl_tcp -a 0.0.0.0 -p 1234`, puis l'adresse du PC dans la carte « Source ».

## Essayer sans clé (émulateur)

```
set DAB_DEMO_IQ=%TEMP%\dab-demo.iq
gradlew testDebugUnitTest --tests "*DemoSignal*"
python tools/fake_rtl_tcp.py %TEMP%\dab-demo.iq --only 220352000
```

Dans l'appli : DAB+ → Source « Serveur rtl_tcp », adresse `10.0.2.2`, port `1234` → Rechercher. L'« Ensemble Démo » apparaît sur le canal 11C avec 3 stations (audio : silence AAC-LC).

## Tests

`DabTest` fait passer un ensemble DAB+ synthétique (émetteur `DabTransmitter` : FIC, superframes, entrelacement, OFDM, bruit, 2,3 kHz de décalage) dans le récepteur et vérifie labels et trames audio. `DspTest` couvre FM mono/stéréo et AM.

```
set JAVA_HOME=C:\Program Files\Android\Android Studio\jbr
gradlew assembleDebug testDebugUnitTest
```

## Pas encore validé sur un vrai signal

Le DAB+ n'a été testé que sur le signal synthétique : la première écoute réelle dira si les conventions de la norme sont bien lues. Le sens du désentrelacement temporel est détecté automatiquement (3 variantes, choix par le firecode).

## À faire

- RDS en FM (nom de station, texte), DLS et diaporama en DAB+.
- Pilote USB intégré (libusb + librtlsdr RTL-SDR Blog en NDK) pour se passer de l'appli driver.
- Rééchantillonnage contre la dérive d'horloge clé / audio.
- Tuner FM intégré de certains anciens téléphones : propre à chaque fabricant, à voir modèle par modèle.
