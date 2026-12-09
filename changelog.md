### Moving Elevators 1.4.14
- Fixed crash when breaking the elevator controller the cabin is moving to
- Fixed crash when an elevator arrives at a floor blocked by another elevator's controller
- Fixed elevators sharing a controller column losing their settings when the world is reloaded
- Fixed crash when an elevator controller is removed right after being placed
- Fixed elevator cabins and the controller preview jittering far from the world origin
- Fixed elevators sometimes keeping floors whose controller no longer exists
- Fixed remote elevator panels loading the chunk of their elevator
- Fixed moving elevator cabins turning into other blocks after adding or removing mods
- Fixed Minecraft dependency also accepting Minecraft 26.2
- Fixed elevator not moving to floors with water, grass or light blocks in the way
- Fixed modified clients being able to change elevators from anywhere
- Fixed controllers carried by another elevator leaving behind a floor that doesn't work
- Fixed wrong lighting and connected textures on moving elevators below y=0
- Elevators placed from structures and schematics now keep their cabin size, offsets and speed
- Fixed moving elevators sending the contents of chests in the cabin to all players

### Moving Elevators 1.4.13
- Fixed errors in the log caused by leftover texture files

## Update to Minecraft 26.3

### Moving Elevators 1.4.12b
- Added icon and banner images for new NeoForge 26.2.0.50-beta mod list

### Moving Elevators 1.4.12a
- Fixed crash on dedicated server

## Update to Minecraft 26.2

## Update to Minecraft 26.1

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
- Initial release of Moving Elevators for Minecraft 1.21.11
