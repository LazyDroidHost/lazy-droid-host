# Private repositories and other git servers

A website doesn't have to come from a public GitHub release. The phone can also take it from **a branch in any git repository**:
private or public, on GitHub, GitLab, Codeberg, or on a server of your own such as Gitea or Forgejo.

- **The branch has the finished files,** not the source. The phone builds nothing.
- **Each new commit there is a new version.** The phone looks every 15 minutes, as it does for releases.
- **One login is enough** for all websites from the same git server.

| | GitHub releases | A branch |
| --- | --- | --- |
| Repository | Public, on GitHub | Public or private, on any git server |
| Login | None | An SSH key, or a password or token |
| What the phone installs | The newest release | The newest commit |

## 1. Fill the branch

The guides and the app call the branch `ldh`, but any name works. It needs one of these at the top:

| What you have | What goes into the branch |
| --- | --- |
| A website | Its files, with `index.html` at the top. Or a [`site.zip`](SITE-PACKAGE.md#the-zip) |
| A web app with a program | [`ldh-app.zip` and `ldh-app.zip.sig`](WEB-APPS.md#making-one) |

**The commit message is the name of the version,** if it's a single word with a number in it, such as `v1.2.0` or `2026-12-30`. Otherwise the
app shows the start of the commit's number.

### On GitHub, Gitea and Forgejo

This workflow does it for each tag such as `v1.2.0`. It's for a site that is built with `npm run build` into the folder `dist`. Save it as
`.github/workflows/ldh.yml`, or on Gitea and Forgejo as `.gitea/workflows/ldh.yml`:

```yaml
name: Publish to the phone

on:
  push:
    tags: ["v*"]

permissions:
  contents: write

jobs:
  publish:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v7
      - uses: actions/setup-node@v7
        with:
          node-version: 26
      - run: npm ci && npm run build            # your build
      - name: Push it to the branch ldh
        env:
          TOKEN: ${{ github.token }}
        run: |
          cd dist                               # the folder with your index.html
          git init -q -b ldh
          git add -A -f
          git -c user.name=ldh -c user.email=ldh@example.com commit -q -m "$GITHUB_REF_NAME"
          git push -q -f "${GITHUB_SERVER_URL/:\/\//://ldh:$TOKEN@}/$GITHUB_REPOSITORY.git" ldh
```

`push -f` replaces the branch each time, so your repository doesn't grow with every version. The phone keeps the last three by itself.

On a server of your own, workflows need a runner. If you have none, do the last step [by hand](#by-hand).

### On GitLab

Save this as `.gitlab-ci.yml`. First, allow it to push: in the project, under **Settings > CI/CD > Job token permissions**, turn on
**Allow Git push requests to the repository**.

```yaml
publish:
  image: node:26
  rules:
    - if: $CI_COMMIT_TAG
  script:
    - npm ci && npm run build                   # your build
    - cd dist                                   # the folder with your index.html
    - git init -q -b ldh
    - git add -A -f
    - git -c user.name=ldh -c user.email=ldh@example.com commit -q -m "$CI_COMMIT_TAG"
    - git push -q -f "https://gitlab-ci-token:$CI_JOB_TOKEN@$CI_SERVER_HOST/$CI_PROJECT_PATH.git" ldh
```

### By hand

In the folder with the finished files, with your own address at the end:

```sh
git init -q -b ldh
git add -A -f
git commit -q -m "v1.2.0"
git push -f git@git.example.com:me/blog.git ldh
```

### A web app with a program

Build, pack and sign it as in [Making one](WEB-APPS.md#making-one). Then put only `ldh-app.zip` and `ldh-app.zip.sig` into a new folder, and
push that as above. Two things have to fit together, or the phone refuses it:

- **The version you sign is the commit message:** `ldh sign ldh-app.zip me/app v1.2.0`, and then `git commit -m "v1.2.0"`.
- **The repository you sign for has no server in front:** `me/app`, not `git.example.com/me/app`.

## 2. Add the git server to the phone

In the app, open **Settings > Git servers** and tap **Add a git server**. Or start from the website: paste the address of its repository, and the
app offers to add the server.

1. **Address:** the name of the server is enough, such as `git.example.com`. The address of a repository works too. If the server uses another
   port for SSH, write it as `ssh://git.example.com:2222`.
2. **Login:** choose one of these.

| Login | Good to know |
| --- | --- |
| **SSH key** | The phone makes a key, or you paste one that you have. The private part stays on the phone, encrypted |
| **Password or token** | Over https. Best is a token that may only read. GitHub takes no password here, only a token |
| **No login** | For public repositories |

3. Tap **Connect**.

**Is this your server?** The app asks that for a server that it can't check by itself: for every SSH server except GitHub and GitLab, and for
one with a certificate of its own. Compare the fingerprint with the real one, so nobody else can take the server's place. On the server, this shows it
for SSH:

```sh
ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub
```

Gitea's own SSH server and the one in a container have other files for that. Then this shows it, from a computer that already trusts the server:

```sh
ssh-keygen -lF git.example.com
```

## 3. Give the key to the git server

Only for an SSH key: the app shows the **public key**. Tap **Copy** and add it on the git server.

| Where | A key for one repository (safest) | A key for all your repositories |
| --- | --- | --- |
| GitHub | The repository's **Settings > Deploy keys**. Leave **Allow write access** off | **[Your settings > SSH and GPG keys](https://github.com/settings/keys)** |
| GitLab | The project's **Settings > Repository > Deploy keys** | **[Your settings > SSH Keys](https://gitlab.com/-/user_settings/ssh_keys)** |
| Gitea, Forgejo, Codeberg | The repository's **Settings > Deploy Keys**. Leave **Enable Write Access** off | **Your settings > SSH / GPG Keys** |

**Why a deploy key is safer:** it opens only that repository, and only for reading. A key in your own settings can do all that you can.

**On GitHub, a deploy key works for only one repository.** For a second one, add GitHub again in the app: each entry has a key of its own.

Then tap **Test**. If it says "It answers, and knows the key", you're done.

For a token instead of a key:

- **GitHub:** [make a fine-grained token](https://github.com/settings/personal-access-tokens/new), choose the repositories, and under
  **Repository permissions** set **Contents** to **Read-only**. As the user name, enter your own. When the token expires, the app says so.
- **GitLab:** a token with the scope `read_repository`.
- **Gitea, Forgejo, Codeberg:** a token with **repository: Read**, under **Your settings > Applications**.

## 4. Install the website

Add a website. Under **From**, choose the git server, enter the **repository** such as `me/blog`, and check the **branch**. Then tap **Install**.

From elsewhere, it works too: on the [admin page](ADMIN.md), in [LDH Companion](https://github.com/LazyDroidHost/ldh-companion), and with
[`ldh`](https://github.com/LazyDroidHost/ldh-cli):

```sh
ldh add git@git.example.com:me/blog.git
ldh add git@git.example.com:me/blog.git branch=pages
```

**Logins are only entered in the app itself.** The admin page, LDH Companion and `ldh` show the git servers and their public keys, but never a password
or private key.

## Later

- **A new password, token or key:** open the git server, tap **Replace login**. All its websites use the new one at once.
- **Another branch or repository:** on the website's **Settings**, tap **Change**.
- **Another phone:** a [backup](GETTING-STARTED.md#move-to-another-phone) has the git servers in it, but not their passwords and keys. After restoring it,
  the app shows which logins to enter again.

## If it doesn't work

| The app says | What to do |
| --- | --- |
| "... doesn't know the SSH key of this phone" | Add the public key on the git server, as in step 3 |
| "... doesn't accept this user name and password" | Tokens expire. Make a new one, and tap **Replace login** |
| "... has no repository ..., or this login isn't allowed to read it" | Check the name. For a deploy key, check that it's in this repository |
| "... has no branch ... yet" | Look at the git server if the workflow has run, and what the branch is called |
| "There is no index.html at the top of the branch" | The branch has the source, or the files are in a folder. It needs the content of the folder that your build makes |
| "... isn't the server from before" | Somebody has set the server up again, or something is wrong. Ask who runs it. Then tap **Test** and compare the fingerprint |
| "... needs its login again" | After a backup was restored. Tap **Replace login** |
| "Can't reach ..." | Is the server on? If it's only in your home network, the phone has to be there too |
