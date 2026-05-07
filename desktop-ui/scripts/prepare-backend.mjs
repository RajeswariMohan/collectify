import fs from "node:fs";
import path from "node:path";
import { execSync } from "node:child_process";

const desktopRoot = process.cwd();
const projectRoot = path.resolve(desktopRoot, "..");
const targetDir = path.join(projectRoot, "target");
const backendOutDir = path.join(desktopRoot, "build", "backend");
const backendJarPath = path.join(backendOutDir, "invoicechaser.jar");

function runMavenPackage() {
  execSync("mvn -q -DskipTests package -f ../pom.xml", {
    cwd: desktopRoot,
    stdio: "inherit"
  });
}

function selectBackendJar() {
  const entries = fs.readdirSync(targetDir, { withFileTypes: true });
  const jars = entries
    .filter((entry) => entry.isFile())
    .map((entry) => entry.name)
    .filter((name) => name.endsWith(".jar") && !name.endsWith(".jar.original"))
    .map((name) => {
      const fullPath = path.join(targetDir, name);
      const stat = fs.statSync(fullPath);
      return { fullPath, mtimeMs: stat.mtimeMs, size: stat.size };
    })
    .sort((a, b) => (b.mtimeMs - a.mtimeMs) || (b.size - a.size));
  if (jars.length === 0) {
    throw new Error("No backend jar found in target/. Run Maven package first.");
  }
  return jars[0].fullPath;
}

function copyBackendJar(jarPath) {
  fs.mkdirSync(backendOutDir, { recursive: true });
  fs.copyFileSync(jarPath, backendJarPath);
  console.log(`Bundled backend jar: ${backendJarPath}`);
}

runMavenPackage();
const latestJar = selectBackendJar();
copyBackendJar(latestJar);
