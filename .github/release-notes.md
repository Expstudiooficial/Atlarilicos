**On a Windows PC:** download `AtlarilicOS.exe` and open it. It gets the rest by itself. If you have an older version, it offers the update by itself; or close the phone and open the new program. Your apps and files stay.

**On a phone:** `atlarilic-2.0.2-arm64.img.xz`. This erases the phone. Read "Put it on a phone" in the README first.

**Just looking, on any phone or in Virtual Master:** `Try-Atlarilic-2.0.2.apk`. It puts our home screen and apps on any Android 8 or newer, and changes nothing else. This is not the whole system.

**Only the apps:** the `.apk` files install on any Android 8 or newer phone. If one does not go over the older version, remove that first.

### 2.0.2: fixes
- **AI Chat no longer closes by itself.** When Atla finished a task, AI Chat could crash while it put its screen memory away.
- **AtlaDrop is calm now.** Its page was drawn again every second, so it blinked and jumped back to the top as if it started again, and phones changed places in the list. Now it changes only when something does. Text from a computer also reaches the clipboard every time.

Already on 2.0.0? Antivirus, *Update or go back: Atlarilic apps*, gets only AI Chat and Server.

### New in 2.0: everything talks to everything
**AtlaDrop** (in the app list, or *Share* from any app)
- Photos, videos, files and text go straight from phone to phone. No internet, no cloud, no account
- Both phones need AtlaDrop open and the same Wi-Fi. No shared Wi-Fi? *Link two phones straight to each other* makes a direct Wi-Fi link
- Sealed on the way (X25519 and ChaCha20-Poly1305, fresh keys each time). Both phones show the same four digits: if they match, nobody is in between
- Nothing comes in until you tap *Take it*. Files land in Downloads, folder AtlaDrop. Text goes to the clipboard
- **Beam to a computer**: open the address it shows in any browser on the same Wi-Fi. Drop files in, send text both ways, download files from the phone. This part is plain http with a secret address, so use it at home, not on a cafe's Wi-Fi

**Atla is faster and does more**
- Timers, alarms, flashlight, Wi-Fi, Bluetooth, dark mode, volume, brightness and opening apps happen at once, without the AI and without the internet
- Hold the side key for Atla: AI Chat has a button that opens the right Android page
- Aluminium's *Sum it up with Atla* puts a short summary of the page in Atla's pop-up
- Your own programs from Code can be Atla's tools: in Code, a program's menu, *Let Atla run it*. Then say "run my weather script for Vienna"
- It slows down when the phone gets hot

**Camera**
- The steady helper now learns each lens on its own: wide, main and tele
- When the phone gets hot it looks less often and keeps video at 30 frames

**More**
- **Macros** find buttons that moved: a tap remembers what the button says, and finds it again when the app puts it somewhere else. If two look the same, it taps the usual place
- **Code**: *Put on the home screen* makes a button that runs a program
- **Looks as files**: Control, Looks, *Save this look as a file* and *Open a look file*. Share yours. A look file can change only colours, water, motion, wallpaper and icons
- **Update one app at a time**: Antivirus, *Update or go back: Atlarilic apps*. Each file is checked against GitHub's fingerprint, and Android checks our signature. If an update is bad, *Go back to the built-in version* keeps your data
- **Check that everything works**: one page in Control shows what each app still needs from Android, and opens the right place

**Honest part**: all of this passed its tests on a computer and was built for the phone, but none of the 2.0 parts were tried on a real phone yet. AtlaDrop between two real phones and the direct Wi-Fi link are the most likely to need fixes. Tell us.

### From 1.6: Atla, our own AI helper
iPhones have Siri, others have Gemini, and now Atlarilic has **Atla**. Tell it what you want and it does it on your phone, in any app: it looks at the screen, taps, types, scrolls, opens and closes apps, and tells you when it is done. A drop of water stays at the top with what it is doing and a **Stop** button.

**Open it** from the water panel, with any gesture of the home screen, from Android's quick settings, or the way your phone calls its assistant. Talk or type.

**Try saying**
- "Open YouTube and scroll Shorts for 20 minutes"
- "What is on my screen?" or "Explain this page to me"
- "Fill in this form, my name is Alex"
- "Turn on dark mode and set the brightness to 30"
- "Set an alarm for 7:00", "Close Chrome", "Remember that I like window seats"

**You choose the AI** (AI Chat, *Atla*)
- **With your own key**: Gemini, Claude, ChatGPT, OpenRouter, or a server of your own. Fast and smart. Its maker may charge you, and it gets what you ask and pictures of your screen while Atla works
- **On the phone itself**: Gemma 4 E4B, a 4.6 GB download that Atla offers. Nothing leaves the phone. If it does not fit into memory it streams from storage. This is slow: tens of seconds for each step on a strong phone, minutes on a small one

**It sees like a film**: while it works, the screen runs through its memory all the time, and it gets the last moments as several pictures. It can watch a clip for up to 20 seconds. The screen is never saved.

**What it never does alone**: before it pays, buys, sends, posts, deletes, installs or signs in, it asks you, and the phone checks that, not only the AI. Passwords it cannot read and leaves to you. It stops when the screen goes off. Keys are locked by the phone and are in no backup.

**What it is not**: it does not listen in the background, so there is no "Hey Atla". Speaking needs a speech service on the phone or a Gemini key. AIs make mistakes, so keep an eye on it. We checked it on test phones with a pretend AI, and Gemma 4 on a computer. Not tried yet: real keys, talking to it, and Gemma on a real phone. Tell us how yours does.

### Better in 1.6
- **The water panel goes away** when you push it up, and nothing behind it can be touched while it is open
- Music in the panel has a line of its own on narrow phones

### New in 1.5: everything is water
The water panel can also take the place of Android's quick settings: Control, *Water panel*, pull down from the right half or the whole width. Messages from your apps show in it, one to open, one or all to clear. The water wallpaper can be on the lock screen too.

Every button is a round drop. Switches are drops that stretch and let go, sliders are little rivers, progress is a bowl that fills. Touch something and rings run out from your finger; lean the phone and the water leans too. The motion is real water maths, drawn on the graphics chip, and it stops when nothing moves, so it is easy on the battery. Bored? Shake the phone. Really shake it. Prefer the old look? Control, *Looks and home screen*, *Ready-made looks*, *Pearl*.

The start-up picture, the window on a Windows PC and Maker, the 3D printing app, are made of water now too.

**The water itself** (Control, *Looks and home screen*, *Water*)
1. Strength of the waves
2. Thickness, from water to honey
3. Shine
4. Rings where you touch, on or off
5. Water that leans with the phone, on or off
6. The sound of a drop on every touch
7. Still water while the phone saves power

**Wallpaper**
8. A water wallpaper with light that plays on it
9. Rings where you touch it
10. It can stand as high as the battery is full
11. Rain

**Water panel** (swipe down with two fingers on the home screen, open the side panel in any app and tap the drop, or put the drop between Android's own quick settings)
12. Brightness, volume and switches as glasses of water, over every app
13. Real switches for Wi-Fi, mobile data, Bluetooth and airplane mode, without a detour through settings
14. Music: what plays, and its buttons
15. A slider for the flashlight, on phones whose lamp can be dimmed
16. You choose the buttons, and how many stand in a row

**New things the phone can do** (in the panel, and for any gesture)
17. Quiet: no calls or messages
18. Keep the screen on
19. Darker than dark, for the night
20. Warm light for the evening
21. Grey screen, against scrolling too long
22. Sleep timer: the sound fades out and the phone locks
23. Water timer: a bowl that runs dry, and rings
24. Spirit level, made of water
25. Sticky notes on the home screen
26. Undo the last change to the home screen
27. Shake the phone to do any of this

**Clock, battery and icons**
28. A clock with digits full of water, as high as the battery
29. Count the days to a date
30. Reminders to drink water, and how many glasses you had today
31. A bowl fills up when the charger goes in
32. Tell me when charging reaches a number you choose
33. Icons as drops of water
34. Icons that wobble under your finger
35. Dock icons that rise like a wave

Android's own quick settings belong to Android and only take over our colour. The water panel is our answer to them.

### New in 1.4.2
**Atlarium, our own store.** It opens full: more than 5,500 free apps from F-Droid and IzzyOnDroid, with pictures, kinds of apps, search that forgives a wrong letter, updates, and a list of all you have.
- **Google Play too**: if an app is not in Atlarium, one tap looks for it in Google Play through Aurora Store, without a Google account. Links to Google Play open here as well
- Every app is checked before it installs: the list is signed by its shop, the file must be the promised one, and the key must fit
- Updates come by themselves on Wi-Fi

**Google services.** Push messages, maps and sign in for apps that need Google. This is microG, a free rebuild that tells Google much less than the original. Switch it off at the first start or in Control, *Google services*. Google's own Play Store is not included, because Google does not allow it. Bank apps, paying with the phone and some games may still refuse to start.

### New in 1.4.1
- **Store** has its own icon on the home screen. It is the place to get apps
- **Apps from Google Play**: Aurora Store is at the top of the Store and gets the free ones without a Google account. Google does not let us ship its own Play Store. Bank apps, and apps that need Google's services, may not work
- **Try Atlarilic** is a new app for looking at Atlarilic on your normal phone or in a virtual one
- PC Apps: *Close the program* is at the top of the menu, not hidden at the end
- On other Android phones, our Store works too: Android asks you before each app

### New in 1.4
**PC Apps: Windows programs on your phone. Experimental, and off until you switch it on** in Control under *Windows programs*.
- Opens `.exe` files, installers, and ZIPs with a program in them. Everything runs in a sandbox and sees none of your files
- **Touch buttons** for the mouse, WASD, arrows, keys and more. Move them, make them bigger or smaller, add and remove them. Every program remembers its own
- A finger works as the mouse: tap to click, drag, hold for a right click, two fingers to scroll. Or use the screen like a touchpad. A real mouse and keyboard work too
- With sound, and with copying text between the phone and the program
- The first time it downloads Wine, and asks you before it does

Small and older programs work best. Big new games mostly do not, programs that need .NET often do not start, and everything is slower than on a PC.

This was tried on the test phone and on an ARM computer, not on a real ARM phone yet. Tell us which programs work for you.

### New in 1.3.1
Five everyday apps of our own. They take the place of Android's phone, messages, calendar, contacts and camera apps. What you saved in the old ones stays, because the new ones read the same data.
- **Calls**: see who called and how often, search while you type, notes and reminders for calls, decline with a message, block numbers
- **Texts**: messages with pictures, search, sending later, and a page of its own for the codes that websites send
- **Planner**: month, week, list and to-dos, a widget, and typing like "Dentist Friday 3pm"
- **People**: birthdays, joining double entries, sharing with a QR code
- **Camera** with a level lock: the video stays level, however you turn the phone. Also timer, grid, settings by hand, and photos that straighten themselves

Sending pictures by message and calls with several people were not tried with a real network yet, and the camera was not tried on a real phone. Tell us if something is off.

### New in 1.3
- **Aluminium**, our own browser. Blocks ads, trackers and most cookie questions, has tabs with groups, two pages side by side, reading view, private tabs, passwords, offline pages and your own scripts. **Put a frame around any piece of a website and it becomes a widget** on the home screen
- **Files works like the explorer on a computer**: tabs, folder tree, address bar, command bar, columns, preview, right-click and keyboard shortcuts. Also new: undo, compare and sync two folders, sort files into folders, split and join, resize pictures, and search words such as `kind:image size:>10mb`
- **The phone as a computer**: plug in a monitor or TV and it gets a desktop with windows, a taskbar and a start menu. The phone becomes its mouse and keyboard. No monitor? Control, *Phone as a computer*, *Try it on this screen*. This part is new and was not tried with real monitors yet
- **Computer mode on Windows**: a button beside the phone's window, or F11, turns the phone into a full screen desktop and back
- **A longer first start** with a checklist: tick the apps you want and they install by themselves, straight from their makers. Gmail, YouTube and more go on the home screen as websites
- **Maker**, a 3D design and printing app for Bambu Lab printers. [For Windows too](https://github.com/Expstudiooficial/Atlarilicos/releases/tag/maker-v0.1.1)

### Better
- When an app saves or opens a file, our own Files window opens instead of Android's old one
- Computer mode always lies the right way around and fills the whole monitor
- On PCs, Android no longer restarts when an app is closed. This was a fault between Google's emulator and its graphics driver
- A new phone greets you instead of showing a lock screen
- Links open in Aluminium, or in the browser you choose instead
- Maker and PyCmd can be uninstalled. Hold the icon to remove one, and bring it back in Control
- The app checklist asks before it uses mobile data
- The side panel no longer opens locked apps without the PIN

Windows may say the program is from an unknown publisher: it is not signed with a paid certificate. `SHA256SUMS` lists the fingerprint of every file.
