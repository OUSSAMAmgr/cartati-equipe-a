#!/usr/bin/env bash
# Récupère les contrats OpenAPI épinglés depuis cartati-socle (source de vérité unique) dans
# target/contracts/ (non versionné). Aucune copie des contrats n'est commitée dans ce dépôt.
#
# Usage : scripts/fetch-contracts.sh [tag]
#   tag   : version des contrats (défaut : contenu du fichier contracts.version, ex. contracts-v1.0.0)
# Source des contrats, par ordre de priorité :
#   CARTATI_SOCLE_DIR : clone local de cartati-socle (défaut : ../cartati-socle)
#   CARTATI_SOCLE_GIT : URL Git de cartati-socle (CI), utilisée si le clone local est absent
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/.." && pwd)"
tag="${1:-$(tr -d '[:space:]' < "$repo_root/contracts.version")}"
socle_dir="${CARTATI_SOCLE_DIR:-$repo_root/../cartati-socle}"
out_dir="$repo_root/target/contracts"

tmp_dir=""
cleanup() { [ -n "$tmp_dir" ] && rm -rf "$tmp_dir"; return 0; }
trap cleanup EXIT

if git -C "$socle_dir" rev-parse --git-dir > /dev/null 2>&1; then
  source_repo="$socle_dir"
elif [ -n "${CARTATI_SOCLE_GIT:-}" ]; then
  tmp_dir="$(mktemp -d)"
  git -c advice.detachedHead=false clone --quiet --depth 1 --branch "$tag" "$CARTATI_SOCLE_GIT" "$tmp_dir/socle"
  source_repo="$tmp_dir/socle"
else
  echo "ERREUR : cartati-socle introuvable ($socle_dir). Définir CARTATI_SOCLE_DIR ou CARTATI_SOCLE_GIT." >&2
  exit 1
fi

if ! git -C "$source_repo" rev-parse --verify --quiet "refs/tags/$tag" > /dev/null; then
  echo "ERREUR : le tag $tag n'existe pas dans cartati-socle." >&2
  echo "Tags disponibles : $(git -C "$source_repo" tag --list 'contracts-v*' | tr '\n' ' ')" >&2
  exit 1
fi

specs="$(git -C "$source_repo" ls-tree --name-only "$tag" contracts/ | grep -E '\.ya?ml$' || true)"
if [ -z "$specs" ]; then
  echo "ERREUR : aucun contrat dans contracts/ au tag $tag." >&2
  exit 1
fi

rm -rf "$out_dir"
mkdir -p "$out_dir"
for spec in $specs; do
  git -C "$source_repo" show "$tag:$spec" > "$out_dir/$(basename "$spec")"
done
echo "$tag" > "$out_dir/VERSION"

echo "Contrats $tag copiés dans target/contracts/ :"
for spec in $specs; do echo "  - $(basename "$spec")"; done
