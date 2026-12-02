# My Cards

This is just a simple K-pop photocard collector. It won’t provide you with any of the latest information about photocards. It’s simply a personal collector for you to keep track of the photocards you own, so you don’t buy duplicates.

## Features

- Add or check a photocard using the camera or a photo from the gallery. The camera fires its flash for photos when the device has a flash unit.
- Drag four crop corners, validate the card's 1:1.55 aspect ratio (within 5%) and limit edge tilt to 10°, then correct the perspective to 512 × 768.
- The camera guide and saved camera image share a CameraX viewport built from the laid-out preview bounds before camera binding; guide corners are transformed into the captured image's crop and rotation coordinates before opening the editor.
- Compare cards locally using the packaged BoVW vocabulary, SIFT features, and RANSAC verification. Checking never adds a card.
- Store card photos in `Pictures/My-Cards` and card features in the app's private SQLite database.
- Browse cards in a one- to four-column grid: pinch in for more columns and pinch out for fewer. Open a card to pinch-zoom it, or delete, import, and re-index cards. Import can also move cards from the previous private-storage version into `Pictures/My-Cards`.
- Importing JPEGs from another folder leaves the originals untouched and saves upright 512 × 768 copies in `Pictures/My-Cards`. Repeat imports skip unchanged sources; a changed source is imported as a new card, preserving the earlier copy. Selecting `Pictures/My-Cards` instead asks permission before overwriting images that need resizing. Photos with other aspect ratios are stretched, and resizing removes their original metadata.

Comparison verifies every card in the collection, then displays only the five highest-ranked card faces, ordered by RANSAC inlier count and then inlier ratio. Weak or zero-feature matches may appear if they rank among the highest. The results use a lazy list; comparing very large collections can take longer because every card is checked before results appear.

Photos are public shared files while the index and feature data remain private to the app. If the app is reinstalled, use **MY CARDS → IMPORT** to index saved JPEGs again. This project has no cloud backup.
