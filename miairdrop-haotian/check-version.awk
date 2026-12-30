$1 == "Packages:" { installed=1; next }
$1 == "Hidden" && $2 == "system" && $3 == "packages:" { exit }
installed && $1 ~ /^versionCode=/ {
    sub(/^versionCode=/, "", $1)
    supported=($1 ~ /^[0-9]+$/ && $1 + 0 >= minimum)
    exit
}
END { exit !supported }
