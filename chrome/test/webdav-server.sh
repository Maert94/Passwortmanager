# echter Apache-WebDAV-Server wie auf der Synology; $1=HTTP-Port $2=HTTPS-Port
D=/tmp/dav; rm -rf $D; mkdir -p $D/files/passwoerter $D/lock $D/run; htpasswd -bc $D/pw tresor 'nas-Geheim1' 2>/dev/null
openssl req -x509 -newkey rsa:2048 -nodes -keyout $D/k.pem -out $D/c.pem -days 30 -subj /CN=synology 2>/dev/null; chown -R www-data $D
cat > $D/a.conf <<C
ServerRoot /usr/lib/apache2
ServerName nas
PidFile $D/run/pid
Listen $1
Listen $2
LoadModule mpm_event_module modules/mod_mpm_event.so
LoadModule authn_file_module modules/mod_authn_file.so
LoadModule authn_core_module modules/mod_authn_core.so
LoadModule authz_user_module modules/mod_authz_user.so
LoadModule authz_core_module modules/mod_authz_core.so
LoadModule auth_basic_module modules/mod_auth_basic.so
LoadModule dav_module modules/mod_dav.so
LoadModule dav_fs_module modules/mod_dav_fs.so
LoadModule ssl_module modules/mod_ssl.so
LoadModule socache_shmcb_module modules/mod_socache_shmcb.so
User www-data
Group www-data
DavLockDB $D/lock/db
DocumentRoot $D/files
ErrorLog $D/err.log
LogFormat "%m %U %>s" s
CustomLog $D/acc.log s
<Directory $D/files>
 Dav On
 AuthType Basic
 AuthName NAS
 AuthUserFile $D/pw
 Require valid-user
</Directory>
<VirtualHost *:$2>
SSLEngine on
SSLCertificateFile $D/c.pem
SSLCertificateKeyFile $D/k.pem
</VirtualHost>
C
apache2 -f $D/a.conf
