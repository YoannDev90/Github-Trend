# Ancien client C# vs nouveau client Rust + Compose

Comparatif fonctionnel établi en lisant les deux arbres de sources, pas les
README.

| | Ancien | Nouveau |
|---|---|---|
| Référence | `origin/main` @ `229ea88` | branche `feat/rust-core-compose-multiplatform` @ `33c2e6f` |
| UI | C# / .NET 8 + Avalonia 11, MVVM | Kotlin / Compose Multiplatform |
| Cœur | C# dans le projet `Github-Trend.Core` | Rust (`core/gh-trend-core`) exposé par UniFFI 0.33 |
| Volume | ~11 200 lignes `.cs` + `.axaml` | ~19 100 lignes Rust, ~9 000 lignes Kotlin (dont 3 672 de bindings générés) |
| Tests | aucun projet de test | 70 tests Rust, 6 fichiers de tests Kotlin (desktop) |

Légende : ✅ parité · ⭐ mieux qu'avant · ⚠️ partiel ou différent · ❌ absent

## 1. Flux de tendances

| Fonction | Ancien | Nouveau | État |
|---|---|---|---|
| Source des tendances | API `githubtrending.lessx.xyz/trending` | même API | ✅ |
| Périodes | jour / semaine / mois / tout | idem, « tout » = union des trois périodes dédupliquée (l'amont répond `daily` quand on lui demande `all`) | ✅ |
| Rafraîchissement manuel | bouton | bouton + `Refresh` | ✅ |
| Auto-rafraîchissement | minuteur, intervalle libre | 5–180 min, presets | ✅ |
| Mémorisation de la période | oui | oui (+ mémorisation des langages) | ⭐ |
| Affichage immédiat hors ligne | non, écran de chargement | liste peinte depuis le cache, puis revalidation | ⭐ |
| Indicateur de provenance | non | pastille `live` / `cached` / `stale` | ⭐ |
| Repli sur cache expiré si le réseau échoue | partiel | explicite (`stale`) | ⭐ |
| Enrichissement des dépôts | unitaire, en flux, 20 requêtes parallèles | GraphQL par lots d'alias, taille réglable (0–40) | ⭐ |
| Quota horaire de l'API | non surveillé, les lignes perdaient leurs compteurs sans explication | `X-RateLimit` lu à chaque réponse, budget REST dimensionné sur le reste, avis « quota épuisé » au-dessus de la liste avec un bouton de connexion | ⭐ |
| Réponse vide de l'amont | écran vide, réessai manuel | redemandée jusqu'à trois fois avant d'être crue | ⭐ |
| États vides / erreur / réessai | messages de barre d'état | écrans dédiés + bouton réessayer | ⭐ |

## 2. Filtres et recherche

| Fonction | Ancien | Nouveau | État |
|---|---|---|---|
| Filtre par langage | multi-sélection, une requête par langage | multi-sélection, une requête par langage (au-delà de 12 requêtes, flux global filtré localement) | ✅ |
| Source des langages | 22 langages « populaires » figés (`popular-languages.json`) | 43 langages classés, générés en CI (base Octoverse + comptage mensuel de dépôts) | ⭐ |
| Compteur de dépôts par langage | non | oui | ⭐ |
| Présentation de la liste | colonne unique, défilante | rail à deux colonnes, tous les langages visibles | ⭐ |
| Recherche dans les langages | oui | oui | ✅ |
| Boutons tout / aucun | oui (`All` / `None`) | ligne « All languages » | ✅ |
| Recherche de dépôts | ❌ aucune | nom, description, langage | ⭐ |
| Requête nommant un langage | — | propose « Voir les tendances en X » et bascule le filtre | ⭐ |
| Persistance de la sélection | oui | oui | ✅ |

## 3. Carte de dépôt (liste)

| Élément | Ancien | Nouveau | État |
|---|---|---|---|
| Bannière OpenGraph | oui, avec réglage on/off | oui, en tête de la fiche, avec le même réglage | ✅ |
| Description | oui | oui | ✅ |
| Topics | oui, avec réglage on/off | oui, avec réglage on/off | ✅ |
| Langage + couleur | oui | oui | ✅ |
| Licence | oui | oui | ✅ |
| Étoiles / forks | oui | oui | ✅ |
| Étoiles gagnées sur la période | oui (`+1,6k`) | oui | ✅ |
| Issues ouvertes | ❌ | oui | ⭐ |
| « Mis à jour il y a… » | oui | oui | ✅ |
| Avatars des contributeurs | oui (15 connecté / 5 anonyme) | oui, avec réglage on/off | ✅ |
| Nombre total de contributeurs | oui | dans la fiche : une requête REST `per_page=1` lit la dernière page du lien | ✅ |
| Barre de répartition des langages | ❌ | oui, avec réglage on/off | ⭐ |
| Densité confortable / compacte | ❌ | oui | ⭐ |
| Actions en ligne | ouvrir, étoiler, veiller, masquer, enregistrer | ouvrir, masquer ; étoile, veille et listes dans la fiche | ⚠️ |
| Pied de liste | compteur | compteur + « N masqués · Restaurer » | ⭐ |

## 4. Fiche détail

| Fonction | Ancien | Nouveau | État |
|---|---|---|---|
| Panneau de détail | ❌ (tout est dans la carte, pas de vue détaillée) | fiche pleine largeur, deux colonnes au-delà de 840 dp | ⭐ |
| Étoiles, forks, watchers | partiel | oui | ⭐ |
| Issues et pull requests ouvertes | ❌ | oui | ⭐ |
| Taille du dépôt | ❌ | oui | ⭐ |
| Créé / dernier push | ❌ / oui | oui / oui | ⭐ |
| Dernière release | ❌ | oui (tag + « aucune ») | ⭐ |
| Dépôt archivé | ❌ | oui (pastille) | ⭐ |
| Répartition des langages | ❌ | barre empilée + légende à deux colonnes (% et octets) | ⭐ |
| Topics | dans la carte | dans la fiche | ✅ |
| Page d'accueil du projet | récupérée (`homepageUrl`) | lien affiché quand GitHub en renseigne une | ✅ |
| Nombre de contributeurs | ❌ | oui, tuile « Contributeurs », comptée à la première ouverture puis gardée avec les faits | ⭐ |

## 5. Actions GitHub

| Action | Ancien | Nouveau | État |
|---|---|---|---|
| Ouvrir dans le navigateur | oui | oui | ✅ |
| Étoiler / dé-étoiler | GraphQL, avec confirmation optionnelle | REST, mise à jour optimiste, confirmation réglable (décochée par défaut) | ✅ |
| Veiller / dé-veiller | GraphQL, avec confirmation optionnelle | REST, mise à jour optimiste, confirmation réglable (décochée par défaut) | ✅ |
| Enregistrer dans une liste d'étoiles GitHub | oui : lecture des listes, création à la volée | oui : bouton « Listes » dans la fiche, cases à cocher, création à la volée, l'étoile est posée à l'enregistrement | ✅ |
| Masquer un dépôt | oui | oui | ✅ |
| Voir les dépôts masqués | oui, fenêtre listant les dépôts | fenêtre : restaurer un dépôt ou tout restaurer | ✅ |
| Tout restaurer | oui | oui | ✅ |
| État étoilé / veillé par dépôt | oui | oui, chargé par lots | ✅ |

## 6. Compte et authentification

| Fonction | Ancien | Nouveau | État |
|---|---|---|---|
| OAuth device flow | oui | oui | ✅ |
| Jeton chiffré au repos | AES-GCM + clé locale | AES-256-GCM + clé fichier `0600` | ✅ |
| Profil affiché | nom, login, e-mail | login, nom, avatar | ✅ |
| Portée et expiration de session | oui | ❌ | ⚠️ |
| Rafraîchissement de jeton | oui (jetons expirants, marge 5 min) | ❌ (un jeton OAuth classique n'expire pas) | ⚠️ |
| Déconnexion | oui | oui | ✅ |
| Portées publiques / privées | réglage `PrivateRepoAccessEnabled` | même paire de portées dans la config | ✅ |

## 7. Apparence et préférences

| Fonction | Ancien | Nouveau | État |
|---|---|---|---|
| Thème clair / sombre | oui, défaut sombre | oui | ✅ |
| Thème système | ❌ | oui | ⭐ |
| Thème noir OLED | ❌ | oui | ⭐ |
| Couleur d'accent | ❌ | oui, avec normalisation de la valeur | ⭐ |
| Éditeur de thème | ❌ | oui, avec aperçu et réinitialisation | ⭐ |
| Langue de l'interface | EN / FR (`resx`) | EN / FR (`composeResources`) | ✅ |
| Afficher les bannières | oui | oui | ✅ |
| Afficher les topics | oui | oui, avec réglage | ✅ |
| Afficher les avatars | ❌ | oui | ⭐ |
| Afficher le mix de langages | ❌ | oui | ⭐ |
| Période par défaut | page dédiée avec statistiques | « Se souvenir de la période » : rouverte sur le dernier choix, sans statistiques | ⚠️ |
| Confirmations avant déstar / déveiller | oui, réglables | oui, réglables | ✅ |
| Limite d'enrichissement | ❌ (20 en dur) | réglable | ⭐ |
| TTL des caches | en dur dans `appsettings.json` | réglable dans l'UI | ⭐ |
| Délai d'expiration / tentatives réseau | en dur | réglable | ⭐ |
| Niveau de journal | en dur (Serilog) | réglable à chaud | ⭐ |

## 8. Cache et stockage

| Fonction | Ancien | Nouveau | État |
|---|---|---|---|
| Cache des tendances | oui, 24 h | oui, TTL réglable | ⭐ |
| Cache des détails | oui, 1 h | oui, TTL réglable | ⭐ |
| Cache des couleurs | oui, 24 h | oui | ✅ |
| Cache des images | oui, 1 h, alimenté par l'app | cache disque de Coil dans `<données>/images`, plafonné à 96 Mo, aucune entrée de réglage | ✅ |
| Compteurs par cache | 3 | 3 (trending, couleurs, faits) | ✅ |
| Taille de la base | ❌ | oui | ⭐ |
| Purge par cache | oui | oui | ✅ |

## 9. Journal et diagnostic

| Fonction | Ancien | Nouveau | État |
|---|---|---|---|
| Consultation des logs | page dédiée, liste | fenêtre de suivi en direct, monospace, défilement auto | ⭐ |
| Filtre par niveau | oui (TRC → FTL) | oui (tous / error / warn / info / debug / trace) | ✅ |
| Copier une entrée / tout copier | oui (Ctrl+C, boutons) | bouton « Copier » (presse-papiers système) | ✅ |
| Supprimer le journal courant / tous | oui | « Vider ce fichier » / « Vider tous les fichiers », avec confirmation ; le fichier courant est tronqué pour que l'écriture continue | ✅ |
| Recharger | oui | automatique (sondage 3 s) | ✅ |
| Chemin du fichier affiché | oui | oui | ✅ |
| Raccourcis clavier | Ctrl+F, Ctrl+R, Échap, Ctrl+C | Ctrl+F (recherche), Ctrl+R (rafraîchir), Ctrl+C (copier tout), Échap (fermer / vider la recherche) | ✅ |

## 10. Sauvegarde et à propos

| Fonction | Ancien | Nouveau | État |
|---|---|---|---|
| Export des préférences en JSON | oui | oui (fichier choisi par l'utilisateur) | ✅ |
| Import / restauration | oui | oui | ✅ |
| Version affichée | oui | oui | ✅ |
| OS / architecture / runtime | oui | oui (JVM sur bureau, version Android sur mobile) | ✅ |
| Liens (auteur, dépôt, issues, releases) | oui | dépôt, issues, releases | ✅ |
| Chemins (base, dossier de données) | ❌ | oui | ⭐ |

## 11. Distribution

| Cible | Ancien | Nouveau | État |
|---|---|---|---|
| Linux DEB | oui | oui | ✅ |
| Linux tarball + script d'installation | oui | oui | ✅ |
| Linux RPM | oui | oui, `packageRpm` en CI | ✅ |
| Linux AppImage | oui | ❌ | ❌ |
| Arch PKGBUILD | oui | ❌ | ❌ |
| Flatpak | manifeste présent | ❌ | ❌ |
| Homebrew | formule présente | ❌ | ❌ |
| Windows | installateur Inno Setup (`.exe`) | ❌ | ❌ |
| macOS | `.dmg` produit en CI, jamais testé | ❌ | ❌ |
| Android | APK (tête Avalonia) | APK (même UI Compose) | ✅ |
| Captures d'écran automatiques en CI | ❌ | oui, jointes au run | ⭐ |

## 12. Architecture et qualité

| Sujet | Ancien | Nouveau | État |
|---|---|---|---|
| Cœur partagé desktop / Android | oui (C#) | oui (Rust + UniFFI) | ✅ |
| Base de données | SQLite (SQLitePCLRaw) | SQLite (rusqlite) | ✅ |
| Requêtes GraphQL | fichiers `.graphql` + chargeur | requêtes construites en Rust, alias par lot | ⚠️ |
| Politique réseau | retry + jitter + veille de quota (`X-RateLimit`, `Retry-After`) | retry + backoff, `X-RateLimit` mémorisé et répercuté dans l'UI, deux requêtes gardées en réserve | ✅ |
| Tests automatisés | ❌ | 82 tests Rust, 6 fichiers Kotlin | ⭐ |
| CI | build + release | build + tests + données de langages + préversion avec captures | ⭐ |
| Dépendances vulnérables | a déjà nécessité une montée de SQLitePCLRaw | auditées par `cargo`/Gradle | ⭐ |

## 13. À récupérer, par ordre d'intérêt

1. **AppImage** — le tarball portable en tient lieu ; une vraie AppImage demande
   `appimagetool`, donc un outil de plus dans la CI.
2. **Windows et macOS** — `jpackage` sait produire `.msi` et `.dmg`, mais aucun
   runner ne les construit ni ne les teste aujourd'hui.

## 14. Ce que le nouveau client apporte

- Interface réellement adaptative : rail à deux colonnes, fiche détail pleine
  largeur, densité compacte, thème noir et accent personnalisable.
- Lecture hors ligne assumée : la liste apparaît immédiatement, avec une
  pastille qui dit d'où viennent les données.
- Un seul cœur Rust testé (70 tests) partagé par le bureau et Android, au lieu de
  deux chemins C# non testés.
- Réglages là où l'ancien avait des constantes : TTL, délais réseau, nombre de
  tentatives, taille des lots GraphQL, niveau de journal.
- Classement des langages alimenté par des données générées en CI, au lieu d'une
  liste figée de 22 entrées.
