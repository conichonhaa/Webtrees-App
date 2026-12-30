# Mon Arbre Généalogique

Application Android pour consulter un arbre généalogique [webtrees](https://webtrees.net) depuis son téléphone, avec de vrais écrans natifs plutôt qu'un site web réduit.

**[⬇️ Télécharger la dernière version](https://github.com/conichonhaa/Webtrees-App/releases/latest)** (Android 7.0 ou plus récent)

## Fonctionnalités

**Accueil**
- Anniversaires du jour ou à venir : naissances et mariages des personnes vivantes
- Dernières fiches consultées et fiches modifiées récemment
- Une photo au hasard
- Changement d'arbre en touchant le titre

**Recherche**
- Recherche de personnes dans l'arbre choisi

**Fiche d'une personne**
- Photo de profil, événements et dates au format jj-mm-aaaa
- Parents, conjoints et enfants : un appui ouvre leur fiche
- Galerie des photos de la personne et de ses mariages, en plein écran

**Statistiques**
- Nombre d'individus, de familles, d'événements, de médias et de sources
- Un appui sur un nombre du contenu de l'arbre ouvre sa liste : familles, noms de famille, événements, médias, sources ou dépôts. Chaque ligne mène à son détail, jusqu'à la fiche des personnes
- Dans ces listes, le bouton en forme d'entonnoir affiche le contenu d'un autre arbre du site
- Répartition hommes / femmes, records, moyennes et principaux noms de famille

**Profil**
- « Ma page » du site webtrees, avec connexion automatique

L'application est en lecture seule : elle ne modifie jamais l'arbre. Une connexion Internet est nécessaire.

## Ce qu'il faut côté site

- webtrees 2.2, accessible en **HTTPS** avec un certificat valide
- Le module [webtrees-API](https://github.com/Jefferson49/webtrees-API) de Jefferson49
- Un compte webtrees personnel ayant accès à l'arbre

### Préparer l'accès à l'API

Dans le panneau de contrôle de webtrees, en tant qu'administrateur :

1. Créez un utilisateur technique, réservé à l'API, et donnez-lui accès à l'arbre. Son rôle ne doit pas dépasser « Éditeur » : le module refuse les modérateurs et les administrateurs.
2. Ouvrez les réglages du module webtrees-API et ajoutez un client.
3. Donnez-lui la portée (*scope*) `api_read_member` et associez-le à l'utilisateur technique.
4. Copiez tout de suite le **Client ID** et le **Client Secret** : le secret n'est affiché qu'une seule fois.

## Installation

1. Sur le téléphone, ouvrez la [dernière version](https://github.com/conichonhaa/Webtrees-App/releases/latest) et téléchargez le fichier `.apk`.
2. Ouvrez-le et autorisez l'installation depuis cette source si Android le demande.
3. Au premier lancement, renseignez :
   1. l'adresse du site, par exemple `genealogie.monsite.com` ;
   2. votre identifiant et votre mot de passe webtrees ;
   3. le Client ID et le Client Secret de l'API.
4. Sur l'accueil, touchez le titre pour choisir votre arbre.

### Pourquoi deux accès ?

| Accès | Sert à |
|---|---|
| Client ID et Client Secret | Lire les fiches, la recherche et les statistiques par l'API |
| Identifiant et mot de passe | Afficher les photos et « Ma page », que l'API ne fournit pas |

Les photos sont lues avec votre propre compte. Elles n'ont donc pas besoin d'être publiques.

## Confidentialité

- L'application ne communique qu'avec votre site webtrees.
- Le mot de passe et le Client Secret sont chiffrés sur le téléphone, avec une clé gardée par Android.
- Rien n'est copié dans la sauvegarde Android. Sur un nouveau téléphone, il faut refaire la configuration.
- Une page dont le certificat HTTPS n'est pas valide est bloquée.
- La déconnexion les efface.

## En cas de problème

| Symptôme | À vérifier |
|---|---|
| Recherche ou statistiques en erreur | Le Client ID, le Client Secret, la portée `api_read_member` et l'accès de l'utilisateur technique à l'arbre |
| Pas de photos | L'identifiant et le mot de passe webtrees, et le droit de votre compte à voir ces médias |
| Une nouvelle fiche n'apparaît pas sur l'accueil ou dans les statistiques | Les données sont gardées 30 minutes : utilisez « Actualiser » dans le menu |
| Mauvaise photo de profil | C'est la première image attachée à la personne : changez l'ordre des médias dans webtrees |
| « Page bloquée : le certificat… » | Le certificat HTTPS du site : il est expiré ou ne correspond pas à l'adresse |
| « Application non installée » | Désinstallez d'abord une version signée avec une autre clé, par exemple une version de test |

Dans un arbre de plus de 5 000 individus, l'accueil et les statistiques peuvent être incomplets, car l'API limite le nombre de résultats.

## Développement

Kotlin, Material Design, Android SDK 34 (minimum 24), JDK 17.

```bash
git clone https://github.com/conichonhaa/Webtrees-App.git
cd Webtrees-App
chmod +x gradlew
./gradlew assembleDebug
```

L'APK est créé dans `app/build/outputs/apk/debug/`. Le projet s'ouvre aussi directement dans Android Studio.

### Organisation du code

Tout se trouve dans `app/src/main/java/com/genealogie/webtrees/`.

| Fichier | Rôle |
|---|---|
| `HomeActivity.kt` | Accueil |
| `IndividualsActivity.kt` | Recherche |
| `PersonDetailActivity.kt` | Fiche d'une personne |
| `StatisticsActivity.kt` | Statistiques |
| `TreeListActivity.kt` | Listes ouvertes depuis les statistiques et leurs détails |
| `MainActivity.kt`, `WebViewManager.kt` | Pages du site et connexion automatique |
| `Setup*.kt` | Configuration au premier lancement |
| `AppNavigation.kt` | Barre de navigation |
| `WebtreesApi.kt` | Appels à l'API et téléchargement des photos |
| `TreeStatistics.kt`, `TreeContents.kt`, `Anniversaries.kt`, `PersonPhotos.kt` | Calculs à partir des données GEDCOM |
| `PreferencesManager.kt`, `SecretCipher.kt` | Réglages et chiffrement des identifiants |

### Compilation automatique

GitHub Actions compile un APK de test et un APK signé à chaque envoi de code sur `main` ou sur une branche `claude/**`. On les trouve en bas de la page de chaque exécution.

La signature utilise quatre secrets du dépôt : `KEYSTORE_FILE` (le fichier de clés encodé en base64), `KEY_ALIAS`, `KEY_PASSWORD` et `STORE_PASSWORD`.

### Publier une version

1. Augmentez `versionCode` et `versionName` dans `app/build.gradle.kts`, puis fusionnez dans `main`.
2. Créez une release sur GitHub avec un **nouveau tag**, par exemple `v1.2`, et `main` comme cible.
3. L'APK signé est compilé puis ajouté à la release au bout de quelques minutes.

Supprimer une release ne supprime pas son tag. Pour refaire une version sous le même nom, supprimez aussi le tag, sinon l'ancien code sera repris.

## Licence

Ce projet est fourni tel quel, pour un usage personnel.
