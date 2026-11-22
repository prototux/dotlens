# Shared by extract_new.sh and extract_signing.sh (sourced, not run): the libapp.so hashes pinned in
# tools/re/VERSIONS, so a script never trusts a blutter output made from an unexpected binary.
#
# VERSIONS keys: APP_<version with dots as underscores>_LIBAPP_SHA256 = <sha256>, e.g. APP_2_4_1_LIBAPP_SHA256.

RE_VERSIONS=${RE_VERSIONS:-$(dirname "${BASH_SOURCE[0]}")/VERSIONS}

# pinned_libapp <version>: prints the pinned sha256, or nothing.
pinned_libapp() {
    sed -n "s/^APP_${1//./_}_LIBAPP_SHA256 = \([0-9a-f]\{64\}\)\$/\1/p" "$RE_VERSIONS"
}

# version_of_libapp <sha256>: prints the app version whose pinned hash this is, or nothing.
version_of_libapp() {
    sed -n "s/^APP_\([0-9_]*\)_LIBAPP_SHA256 = $1\$/\1/p" "$RE_VERSIONS" | head -n1 | tr _ .
}

# verify_libapp <libapp.so> [version]: checks the file against VERSIONS and prints one plain line.
# Returns 0 when it matches the pin (of <version>, or of any version when none is given), 1 when it does
# not, 3 when <version> has no pin yet and the hash is no other version's (a new app release).
verify_libapp() {
    local so=$1 ver=${2:-} have want other
    [ -f "$so" ] || { echo "libapp.so not found: $so" >&2; return 1; }
    have=$(sha256sum "$so" | cut -d' ' -f1)
    other=$(version_of_libapp "$have")
    if [ -z "$ver" ]; then
        if [ -n "$other" ]; then
            echo "libapp.so is Even app $other (sha256 matches tools/re/VERSIONS)"
            return 0
        fi
        echo "libapp.so sha256 $have matches no version pinned in tools/re/VERSIONS" >&2
        return 1
    fi
    want=$(pinned_libapp "$ver")
    if [ -n "$want" ] && [ "$want" = "$have" ]; then
        echo "libapp.so matches the pinned $ver hash"
        return 0
    elif [ -n "$want" ]; then
        echo "libapp.so sha256 $have is not the pinned $ver hash $want${other:+ (it is app $other)}" >&2
        return 1
    elif [ -n "$other" ]; then
        echo "this libapp.so is Even app $other, not $ver (sha256 $have)" >&2
        return 1
    fi
    echo "no pinned hash for $ver yet: libapp.so sha256 $have"
    return 3
}
