# Local CI gate

`ci-local.sh` runs the repository's Woodpecker pipeline (`.woodpecker/ci.yml`)
locally, without a server. It copies the current tree to a temporary directory
and runs `woodpecker-cli exec` there, so the checkout is never modified.

## Requirements

- Docker running.
- `woodpecker-cli` on `PATH`.
- `git` and `tar` (Git Bash on Windows, or WSL).

## Usage

```sh
tools/ci/ci-local.sh                 # the default pipeline
tools/ci/ci-local.sh .woodpecker/ci.yml
```

On Windows:

```bat
tools\ci\ci-local.cmd
```

From WSL, run `sh tools/ci/ci-local.sh` from the repository root. If the
Android Gradle Plugin tasks fail because a Windows path is bind-mounted into a
Linux container, run the script from a clone in the Linux filesystem instead:

```sh
wsl -d Ubuntu-24.04
cd ~/src/averyn
tools/ci/ci-local.sh
```

Exit code `0` means the gate is green. The script uses a fixed temporary
directory (`/tmp/ci-local-<repo>`) so the named cache volumes stay warm. Set
`CI_LOCAL_WORKDIR` to override it and `CI_LOCAL_TIMEOUT` to change the 3-hour
default.

## The result on GitHub: `--publish`

`main` takes a pull request only with the status `ci/local` green on its head commit. The gate writes it:

```sh
git push && tools/ci/ci-local.sh --publish
```

It refuses a tree with uncommitted changes and a commit that GitHub does not have, so the status is always about what was run. It needs `gh`, signed in with the right to write commit statuses. In a clone whose `origin` is not GitHub (the WSL box below) set `CI_LOCAL_REPO=<owner>/<repo>`, and `GH` to the path of `gh.exe` to use the `gh` of Windows. If a Windows program answers "Exec format error" there, systemd has dropped the registration of WSL: `echo ':WSLInterop:M::MZ::/init:PF' > /proc/sys/fs/binfmt_misc/register`, as root, until the next restart.

A green run also means that every step named in the pipeline wrote its output: a step that was skipped makes the run red.

The status trusts whoever runs the script: it stops a merge by mistake, not a dishonest one.

## The stack: `compose-smoke.sh`

The gate does not start the Compose stack. This does, from generated secrets on a copy of the tree, as its own Compose project (`averyn-smoke`) and on its own ports, so an instance on the same machine is not touched:

```sh
tools/ci/compose-smoke.sh          # all the parts
tools/ci/compose-smoke.sh http     # clean start, signed-in import, backup, wipe, restore, export, account deletion
tools/ci/compose-smoke.sh mail     # the identity provider with a fake mailbox: sign-up, verification code, password reset
tools/ci/compose-smoke.sh map      # a map of a few streets, made and served by the instance; reads from the internet
tools/ci/compose-smoke.sh tls      # the TLS overlay: one published edge, https issuer, HSTS, CSP
tools/ci/compose-smoke.sh web      # a person in a real browser: sign-in, import, detail, account, sign-out
```

Run it for a change to `infrastructure/`, the sign-in, a database migration or the export, and before a release. It needs Linux or WSL with Docker and its `compose` and `buildx` plugins, `curl`, `unzip` and `python3`, and about 2 GB of free memory. It replaces the compose jobs of the disabled GitHub workflow.

## On another machine

When this machine is short of memory, run the gate on a Linux box with Docker, `git` and `woodpecker-cli`, over ssh. Push the branch first; `<box>` is a host of your own ssh configuration, never written here.

```sh
sha=$(git rev-parse HEAD)
ssh <box> "cd averyn && git fetch origin && git checkout --detach $sha && tools/ci/ci-local.sh"
```

Write the commit and the result in the pull request. On a box where `/tmp` is a RAM disk, set `CI_LOCAL_WORKDIR` to a directory on the real disk.

### On Windows: a Linux distribution with its own Docker

Docker Desktop reads the working copy from the Windows disk, and it is slow enough to make backend tests time out. In a WSL distribution with its own Docker engine and a clone on its own disk, the same pipeline took 8 minutes instead of 50 (2026-12-23). It still shares the memory limit of every other distribution, Docker Desktop included.

From the Windows checkout, one command does it: it clones the commit on the disk of the distribution, removes what a killed Docker left behind, caps the memory of the containers and runs the gate there. `--publish` writes the status with the `gh` of Windows.

```sh
git push && tools/ci/ci-wsl.sh --publish          # HEAD; CI_WSL_DISTRO names another distribution than archlinux
```

To set the distribution up:

- Install `docker`, `git` and `woodpecker-cli` (on Arch Linux the package installs it as `woodpecker`: link the name).
- Give the engine a public DNS server in `/etc/docker/daemon.json` (`{"dns": ["1.1.1.1"]}`). Without it `host.docker.internal` resolves to Docker Desktop, and the backend tests stop with "Could not connect to Ryuk".
- Set `CI_LOCAL_WORKDIR` to a directory outside `/tmp`, which is a RAM disk there.
- Limit Gradle in the `gradle.properties` of the `ci-gradle` volume, not in the pipeline: `org.gradle.jvmargs=-Xmx1536m`, `org.gradle.workers.max=2`, `org.gradle.parallel=false`.

## Troubleshooting

**`Could not connect to Ryuk at host.docker.internal:<port>`** in `:backend:test`.
The step reaches the host engine through the mounted socket, so Testcontainers
must also reach the ports the engine publishes. On Docker Desktop that address
is the engine VM and already resolves: do **not** overwrite it with the bridge
gateway (the old setup did, and every mapped port was refused). The pipeline
only adds the gateway alias when the name does not resolve, which is the case on
a plain Linux runner. The same rule applies to local Testcontainers runs: on
Docker Desktop, leave `host.docker.internal` to Docker's DNS.

The pipeline is the gate. GitHub Actions is not: the workflows there are kept
only for history with a `.disabled` suffix, so GitHub never loads them.

## The server (Woodpecker on the Arch box)

The local run is the gate until the server is connected. To connect it (owner action; the repository does not hold hostnames or secrets):

1. Run the Woodpecker server and one agent (Docker backend) on the box, with the forge set to GitHub through an OAuth app that the owner creates. Keep the agent secret and the OAuth secret outside the repository.
2. Enable the repository in the Woodpecker UI. Its pipeline file is `.woodpecker/ci.yml`; the workflow runs on push and on pull request.
3. In GitHub, make `ci/woodpecker/push/ci` (or the `pull_request` context) a required check on `main`.
4. Prove it with a throwaway pull request: a docs-only change must go green, and a deliberate lint error must go red. Then `gh pr checks <n> --watch` replaces `ci-local.sh`.

The Android and backend steps are heavy: give the agent at least 8 GB of RAM and set the Gradle options of the steps to the box, not to this machine.
