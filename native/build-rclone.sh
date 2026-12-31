#!/usr/bin/env bash
set -euo pipefail

cd -- "$(dirname -- "$0")"
export GOWORK=off

build_dir=$(mktemp -d)
trap 'rm -rf -- "$build_dir"' EXIT

rclone_module=github.com/rclone/rclone
go mod download "$rclone_module"
rclone_source=$(go list -m -f '{{.Dir}}' "$rclone_module")

# Patch a private copy so concurrent builds and the Go module cache are unaffected.
mkdir "$build_dir/rclone"
cp -R "$rclone_source/." "$build_dir/rclone/"
chmod -R u+w "$build_dir/rclone"
patch -s -p1 -d "$build_dir/rclone" < rclone-sftp-read-write.patch

cp go.mod go.sum "$build_dir/"
go mod edit -modfile="$build_dir/go.mod" -replace="$rclone_module=$build_dir/rclone"
go build -mod=readonly -modfile="$build_dir/go.mod" "$@" .
