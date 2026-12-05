# Reorder Rename

A small Android app: pick a folder of images, put them in the order you want, and rename
them to `1, 2, 3…` (or `01, 02…`, `001…` — just enough digits) in that order.

You don't need a computer with Android tools. GitHub builds the app for you for free.

## Get the app on your phone

1. **Make a GitHub account.** Go to <https://github.com> and sign up (free).
2. **Create a repository.** Click the **+** at the top right → **New repository**.
   Give it any name (e.g. `reorder-rename`), choose **Public** or **Private**, and click
   **Create repository**.
3. **Upload the project files.**
   - Unzip the project on your computer.
   - On the new repository page, click **uploading an existing file**
     (or **Add file → Upload files**).
   - Open the unzipped `ReorderRename` folder, select **everything inside it**
     (including the `.github` folder) and drag it onto the upload page.
     Dragging the folders keeps their structure.
   - Click **Commit changes**.

   > **The `.github` folder is important** — it tells GitHub how to build the app.
   > Folders starting with a dot are hidden on Mac/Linux (press `Cmd+Shift+.` in Finder
   > to show them; on Windows enable *View → Hidden items*).
   > If it still doesn't upload: in the repository click **Add file → Create new file**,
   > type the name `.github/workflows/build.yml` (the slashes create the folders), paste in
   > the contents of the `build.yml` file from the project, and click **Commit changes**.

4. **Wait for the build.** Open the **Actions** tab of the repository. A run called
   **Build APK** starts automatically and takes about 4–6 minutes. A green tick means it worked.
   (If it doesn't start, click **Build APK** on the left → **Run workflow**.)
5. **Download on your phone.** On your phone's browser, open your repository on GitHub,
   tap **Releases** (on the right, or scroll down) → **latest** → **ReorderRename.apk**.
6. **Install.** Open the downloaded file. Android will ask to allow
   **"Install unknown apps"** for your browser — allow it, go back, and tap **Install**.

Every time you change files in the repository, a new APK is built and replaces the one under
**Releases → latest**. Installing it updates the app (your settings are kept).

## How to use

1. Open **Reorder Rename** and tap **Choose folder**. Pick the folder with your images and
   tap **Use this folder → Allow**. (Recently used folders appear on the start screen.)
2. The images appear in a grid, sorted by name. Use the toolbar to sort by date instead.
3. **Step 1 – select:** tap images to select the ones to rename (or use **Select all**),
   then tap **Next: arrange N images**.
4. **Step 2 – arrange:** only the selected images are shown, each with the number it will
   get. **Touch and hold** a photo for a moment, then drag it to its new spot. Tap **Back**
   to change the selection (your arrangement is kept).
   - **Move several at once:** tap photos to pick them (they shrink and get a check), then
     hold any picked photo and drag. The group moves as one tile showing its number range
     (e.g. 04–07) and lands together, keeping its order. Use **Clear picks** to unpick all.
5. Tap **Rename N files**, check the preview, and confirm.
6. Made a mistake? Back on step 1, tap **Undo** to restore the previous names.

Supported images: `.jpg`, `.jpeg`, `.png`, `.webp`. File extensions are kept as they were.
