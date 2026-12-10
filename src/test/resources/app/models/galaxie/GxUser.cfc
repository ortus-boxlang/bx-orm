/**
 * BLMODULES-334: a script entity with PascalCase property names.
 */
component persistent="true" table="gx_user" {
	property name="UserId" fieldtype="id" generator="native";
	property name="UserName" ormtype="string";
}
