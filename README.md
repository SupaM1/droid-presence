# DroidPresence

An Android application that shows what you are doing on your Discord profile.

## What it does
It find which song is playing or if you are playing a game, and displays it on your Discord profile. It attempts to automatically detect if it is an app or game, and does have an override feature.

## How it works
It looks at your notifications to find which song you are listening to. It DOES NOT read your personal messages. It then uses usage data access to find which game you are playing.

## Permissions
**Notifications:** to show the ongoing status notification.

**Notification Access (Special Permissions)**: To see current song.

**Usage Access (Special Permissions):** To see current game.

## Requirements
- Discord mobile app
- Discord account
- Android device

## Setup
Install APK file and provide required permissons.

## Status
Currently working on fixing bugs and adding more in-app settings.

## Known limitations
Sometimes some issues when pausing music or when disabling send to Discord feature.

## Licence
This project is released under the [MIT Licence](LICENSE).
This licence covers only the code in this repository. The Discord Social SDK
is not included and is subject to Discord's own terms.
