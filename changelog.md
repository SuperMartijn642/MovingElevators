### Moving Elevators 1.4.14
- Fixed crash when breaking the elevator controller the cabin is moving to
- Fixed crash when an elevator arrives at a floor blocked by another elevator's controller
- Fixed elevators sharing a controller column losing their settings when the world is reloaded
- Fixed crash when an elevator controller is removed right after being placed
- Fixed elevator cabins and the controller preview jittering far from the world origin
- Fixed elevators sometimes keeping floors whose controller no longer exists
- Fixed crash when loading elevators from worlds made with old versions of the mod
- Fixed remote elevator panels loading the chunk of their elevator
- Fixed moving elevator cabins turning into other blocks after adding or removing mods
- Fixed elevator not moving to floors with water, grass or light blocks in the way
- Fixed modified clients being able to change elevators from anywhere
- Fixed controllers carried by another elevator leaving behind a floor that doesn't work
- Fixed wrong lighting and connected textures on moving elevators below y=0
- Fixed elevator floor outlines shown with hitboxes enabled overlapping block edges
- Elevators placed from structures and schematics now keep their cabin size, offsets and speed
- Fixed moving elevators sending the contents of chests in the cabin to all players

### Moving Elevators 1.4.13
- Fixed errors in the log caused by leftover texture files

### Moving Elevators 1.4.12
- Added feedback when cabins contain an invalid block or when there are blocks obstructing the destination
- Elevator now decelerates when approaching its destination floor
- Adjusted elevator display layout
- Cabin availability is now lazily cached and shown on elevator displays
- Added config option to allow moving unbreakable blocks
- Increased default elevator size limit to 11 blocks
- Improved elevator rendering for blocks with complex models
- Fixed cabin check when the cabin area of floors overlaps
- Fixed camo data serialization when blocks are added/removed from the game

### Moving Elevators 1.4.11
- Added Turkish translations (thanks to RuyaSavascisi!)
- Fixed elevator blocks turning invisible when certain blocks are used as camouflage
- Fixed entities being ridden by the player sometimes taking damage when the elevator arrives
- Fixed crash when dropping elevator cabin blocks as items
- Fixed crash when rendering elevator with Sodium Extra installed

### Moving Elevators 1.4.10
- Elevator systems will now validate saved controller positions when the chunk they are in gets loaded
- Added Japanese translations (thanks to Konuma Takaki!)
- Added Korean translations (thanks to park-cheolwoo!)

### Moving Elevators 1.4.9
- Fixed issues with block updates when removing/placing elevator cabin

### Moving Elevators 1.4.8
- Improved compatibility with Embeddium, Iris, Oculus, Rubidium, and Sodium
- Fixed elevator placing random blocks instead of air when mods shift vanilla block ids
- Fixed some blocks like doors not being updated after being moved with the elevator

### Moving Elevators 1.4.7b
- Fixed some block types being rendered with wrong translation

### Moving Elevators 1.4.7a
- Fixed crash with Embeddium

### Moving Elevators 1.4.7
- Initial release of Moving Elevators for Minecraft 1.21
