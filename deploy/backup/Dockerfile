# Encrypted backups of the database: the client tools of the same PostgreSQL version, and age for the encryption.
# Used by compose.backup.yaml. Guide: deploy/backup/README.md.
FROM postgres:18-alpine
RUN apk add --no-cache age
COPY backup.sh /usr/local/bin/backup
COPY restore.sh /usr/local/bin/restore
COPY after-restore.sql /usr/local/share/after-restore.sql
RUN sed -i 's/\r$//' /usr/local/bin/backup /usr/local/bin/restore \
    && chmod 755 /usr/local/bin/backup /usr/local/bin/restore
# A new Docker volume takes this owner; a directory of the host must be writable for the user 70.
RUN mkdir /backups && chown postgres:postgres /backups
USER postgres
ENTRYPOINT []
CMD ["backup", "loop"]
