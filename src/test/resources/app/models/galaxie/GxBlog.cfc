<!--- BLMODULES-334..336: a tag-based entity with PascalCase property names, as Galaxie Blog writes them --->
<cfcomponent persistent="true" table="gx_blog">
	<cfproperty name="BlogId" fieldtype="id" generator="native">
	<cfproperty name="BlogName" ormtype="string">
</cfcomponent>
