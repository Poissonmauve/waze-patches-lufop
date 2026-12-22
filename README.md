# Waze patches Forsigh + Lufop

Les patchs [Forsigh](https://github.com/Forsigh/waze-patches), plus l'import des zones de danger Lufop
(dossier `lufop/`). Toutes les 6 heures, une action prend la version la plus récente de Forsigh (stable
ou dev), y ajoute Lufop, compile et publie ; Morphe Manager propose alors la mise à jour.

Source Morphe Manager : patch sources **+** → **Remote** → l'adresse de ce dépôt.

Utilisation : télécharger le zip « Zones de danger EU ASC » sur lufop.net et l'ouvrir avec Waze.
Les radars Radarbot ne sont jamais modifiés : Lufop ajoute seulement ceux qui manquent.

Aucun pays n'est filtré à l'import. En Suisse, les avertisseurs de radars sont interdits (art. 98a LCR).
GPLv3, comme le projet d'origine.
