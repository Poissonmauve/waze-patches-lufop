# Waze patches Forsigh + Lufop + Blitzer.de

Les patchs [Forsigh](https://github.com/Forsigh/waze-patches) (radars Radarbot compris), plus :

- **Lufop** : l'import des zones de danger. Télécharger le zip « Zones de danger EU ASC » sur lufop.net et
  l'ouvrir avec Waze.
- **Blitzer.de** : les radars mobiles en direct, avec la même méthode que
  [morphe-googlemaps-blitzer](https://github.com/v1rtu0s/morphe-googlemaps-blitzer).

Les radars Radarbot ne sont jamais modifiés : Lufop et Blitzer.de ajoutent seulement ceux qui manquent.

Source Morphe Manager : patch sources **+** → **Remote** → l'adresse de ce dépôt.

## Pays où Blitzer.de est en pause

Avertir un conducteur des contrôles de vitesse est interdit dans certains pays, dont la Suisse (art. 98a LCR).
Blitzer.de s'y met en pause : la liste est dans [`lufop/exceptions.txt`](lufop/exceptions.txt). Chacun répond de
l'usage qu'il fait du patch et des modifications qu'il y apporte. D'autres pays s'ajoutent dans Waze : Réglages →
Forsigh Patches → Alerts → Blitzer.de. Radarbot et Lufop ne sont pas filtrés par pays : la loi s'y applique aussi.

## Mises à jour

Toutes les 6 heures, une action prend la version la plus récente de Forsigh (stable ou dev) ainsi que l'adresse et
les en-têtes Blitzer.de de l'autre projet, compile et publie ; Morphe Manager propose alors la mise à jour. En cas
de problème, rien n'est publié et un ticket s'ouvre dans ce dépôt.

GPLv3, comme les projets d'origine.
