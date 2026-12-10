# Curve Runner

A Java arcade game where you jump over traffic cones and crates, slide under drones, and collect coins as day turns into night. A live graph shows how your speed changes as you play.

## Download and play

1. Open **Releases** on this repository and select the latest version.
2. Under **Assets**, download `CurveRunner-v1.4.0.zip`.
3. Extract the ZIP and open a terminal in the folder containing `CurveRunner.jar`.
4. With **Java 11 or newer** installed, run:
5. **[Download Curve Runner for Windows x64 (ZIP)](https://github.com/vritansh-jadav/Curve-runner/releases/download/v1.4.0/CurveRunner-v1.4.0-Windows-x64.zip)**

Right-click the downloaded ZIP, choose **Extract All**, then open the extracted folder and double-click **Play.cmd**. Java is included.

   ```sh
   java -jar CurveRunner.jar
   ```

## Controls

| Action | Keyboard | Mouse |
|---|---|---|
| Start, jump, or retry after a collision | Space | Left-click |
| Slide under a drone | Hold Down Arrow | Hold the right mouse button |

Clear an obstacle for **10 points** and collect a coin for **25 points**. Jump for coins above cones and crates. Slide to collect the coins beneath drones. Your best score carries over between runs while the game is open.

## How the speed works

Curve Runner began as a source-guided reconstruction of the speed mechanic in [Chromium’s dinosaur game](https://github.com/chromium/chromium/blob/90.0.4430.212/components/neterror/resources/offline.js#L552-L557).

At the default setting, the world moves **6 pixels per simulation tick**. After each collision-free tick, the game adds **0.001** to the speed if it is still below **13**. At 60 ticks per second, surviving 10 seconds takes you from **6.0 to 6.6 pixels per tick**. The live graph lets you watch that happen.

We checked the Java implementation against the original JavaScript rule at five checkpoints. One surprising detail survived the reconstruction: because the rule checks the limit *before* adding, floating-point rounding lets the speed settle near **13.001**.

## What we added

- An animated human runner with jumping and sliding moves.
- Three obstacle types with coins positioned to reward a well-timed move.
- Four scrolling districts: city rooftops, a wind farm, a pine ridge, and a harbor bridge.
- A distance-driven daylight cycle. The scenery and lighting repeat at different intervals, so a district can look different on your next lap.
- A starting-speed slider. Try the same jump at **6** and **13** to see how speed changes the timing.

## Run from source

With **JDK 11 or newer** installed, run these commands from the folder containing `CurveRunner.java`:

```sh
javac -encoding UTF-8 CurveRunner.java
java CurveRunner
```

Built with Java Swing and Java2D. No external libraries are required.
